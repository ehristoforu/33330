package obfs

import (
	"bytes"
	"encoding/binary"
	"testing"

	"golang.org/x/crypto/chacha20poly1305"
)

// qwdttRefWrap — независимая копия обфускации qWDTT (go_client/obfs.go,
// server/obfs.go). Нужна как эталон формата: наш Wrap должен давать кадр,
// который этот код принимает, а наш Unwrap — принимать его кадры.
//
// Отличия от прежней реализации Unitt: длина хвоста равна значению
// последнего байта (включая сам байт-длину), а не на 1 больше.
func qwdttRefWrap(t *testing.T, key, payload []byte, ssrc uint32, seq uint16, ts uint32, padTotal int) []byte {
	t.Helper()
	if padTotal < 1 {
		padTotal = 1
	}
	out := make([]byte, 12+len(payload)+chacha20poly1305.Overhead+padTotal)
	out[0] = 0x80 | 0x20
	out[1] = 111
	binary.BigEndian.PutUint16(out[2:4], seq)
	binary.BigEndian.PutUint32(out[4:8], ts)
	binary.BigEndian.PutUint32(out[8:12], ssrc)
	aead, err := chacha20poly1305.New(key)
	if err != nil {
		t.Fatal(err)
	}
	nonce := make([]byte, 12)
	binary.BigEndian.PutUint32(nonce[0:4], ssrc)
	binary.BigEndian.PutUint16(nonce[4:6], seq)
	binary.BigEndian.PutUint32(nonce[8:12], ts)
	sealed := aead.Seal(out[12:12], nonce, payload, out[:12])
	_ = sealed
	out[len(out)-1] = byte(padTotal)
	return out
}

func qwdttRefUnwrap(t *testing.T, key, wire []byte) ([]byte, error) {
	t.Helper()
	if len(wire) < 13 || (wire[0]>>6) != 2 {
		return nil, ErrShort
	}
	seq := binary.BigEndian.Uint16(wire[2:4])
	ts := binary.BigEndian.Uint32(wire[4:8])
	ssrc := binary.BigEndian.Uint32(wire[8:12])
	payloadEnd := len(wire)
	if wire[0]&0x20 != 0 {
		padLen := int(wire[len(wire)-1])
		if padLen == 0 || padLen > payloadEnd-12 {
			return nil, ErrShort
		}
		payloadEnd -= padLen
	}
	nonce := make([]byte, 12)
	binary.BigEndian.PutUint32(nonce[0:4], ssrc)
	binary.BigEndian.PutUint16(nonce[4:6], seq)
	binary.BigEndian.PutUint32(nonce[8:12], ts)
	aead, err := chacha20poly1305.New(key)
	if err != nil {
		t.Fatal(err)
	}
	return aead.Open(nil, nonce, wire[12:payloadEnd], wire[:12])
}

// TestQwDTTFrameFormat — наши кадры принимаются эталонным распаковщиком
// qWDTT и наоборот. Это то, что ломало связь с их сервером: хвост кадра
// был на байт длиннее, сервер срезал AEAD-тег и молча ронял пакет.
func TestQwDTTFrameFormat(t *testing.T) {
	key := DeriveKey("pw", SaltWDTT)
	msg := []byte("DTLS ClientHello payload")

	// 1. Наш Wrap -> эталонный Unwrap qWDTT.
	s, err := New(Config{Key: key, Mode: ModeChacha})
	if err != nil {
		t.Fatal(err)
	}
	pkt, err := s.Wrap(msg)
	if err != nil {
		t.Fatal(err)
	}
	got, err := qwdttRefUnwrap(t, key, pkt)
	if err != nil {
		t.Fatalf("qWDTT rejected our frame: %v", err)
	}
	if !bytes.Equal(got, msg) {
		t.Fatalf("qWDTT got %q want %q", got, msg)
	}

	// 2. Эталонный Wrap qWDTT -> наш Unwrap (все длины хвоста 1..24).
	// Отдельная сессия: replay-окно привязано к SSRC первого пакета.
	s2, err := New(Config{Key: key, Mode: ModeChacha})
	if err != nil {
		t.Fatal(err)
	}
	for padTotal := 1; padTotal <= 24; padTotal++ {
		ref := qwdttRefWrap(t, key, msg, 0x11223344, uint16(padTotal), uint32(1000+padTotal), padTotal)
		out, err := s2.Unwrap(ref)
		if err != nil {
			t.Fatalf("padTotal=%d: we rejected qWDTT frame: %v", padTotal, err)
		}
		if !bytes.Equal(out, msg) {
			t.Fatalf("padTotal=%d: got %q want %q", padTotal, out, msg)
		}
	}
}
