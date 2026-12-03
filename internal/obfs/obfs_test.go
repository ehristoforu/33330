package obfs

import (
	"bytes"
	"testing"
)

func TestChachaRoundTrip(t *testing.T) {
	key := DeriveKey("pw", SaltUnitt)
	a, err := New(Config{Key: key, Mode: ModeChacha})
	if err != nil {
		t.Fatal(err)
	}
	b, err := New(Config{Key: key, Mode: ModeChacha})
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 100; i++ {
		msg := bytes.Repeat([]byte{byte(i)}, 200)
		pkt, err := a.Wrap(msg)
		if err != nil {
			t.Fatal(err)
		}
		got, err := b.Unwrap(pkt)
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(msg, got) {
			t.Fatalf("mismatch at %d", i)
		}
	}
}

func TestSRTPRoundTrip(t *testing.T) {
	key := DeriveSRTP("pw", SaltUnitt)
	a, _ := New(Config{Key: DeriveKey("pw", SaltUnitt), SRTPKey: key, Mode: ModeSRTP, Padding: true})
	b, _ := New(Config{Key: DeriveKey("pw", SaltUnitt), SRTPKey: key, Mode: ModeSRTP})
	msg := []byte("hello srtp")
	pkt, err := a.Wrap(msg)
	if err != nil {
		t.Fatal(err)
	}
	got, err := b.Unwrap(pkt)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(msg, got) {
		t.Fatalf("got %q", got)
	}
}

func TestRejectsTampered(t *testing.T) {
	key := DeriveKey("pw", SaltUnitt)
	a, _ := New(Config{Key: key, Mode: ModeChacha})
	b, _ := New(Config{Key: key, Mode: ModeChacha})
	pkt, _ := a.Wrap([]byte("data"))
	pkt[len(pkt)-1] ^= 0xff
	if _, err := b.Unwrap(pkt); err == nil {
		t.Fatal("tampered packet accepted")
	}
}
