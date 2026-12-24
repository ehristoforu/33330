package baseengine

import (
	"bytes"
	"testing"
)

func buildHelloWithSNI(sni string) []byte {
	name := []byte(sni)
	sniEntry := make([]byte, 0, 5+len(name))
	sniEntry = append(sniEntry, 0, 0, byte(len(name)>>8), byte(len(name)))
	sniEntry = append(sniEntry, name...)
	extBody := make([]byte, 0, 2+len(sniEntry))
	extBody = append(extBody, byte(len(sniEntry)>>8), byte(len(sniEntry)))
	extBody = append(extBody, sniEntry...)
	ext := make([]byte, 0, 4+len(extBody))
	ext = append(ext, 0x00, 0x00, byte(len(extBody)>>8), byte(len(extBody)))
	ext = append(ext, extBody...)
	body := []byte{0x03, 0x03}
	body = append(body, make([]byte, 32)...)
	body = append(body, 0x00)
	body = append(body, 0x00)
	body = append(body, 0x02, 0x13, 0x01, 0x01, 0x00)
	body = append(body, byte(len(ext)>>8), byte(len(ext)))
	body = append(body, ext...)
	hs := []byte{0x01, byte(len(body) >> 16), byte(len(body) >> 8), byte(len(body))}
	hs = append(hs, body...)
	rec := []byte{0x16, 0x03, 0x01, byte(len(hs) >> 8), byte(len(hs))}
	return append(rec, hs...)
}

func TestHRRDesyncPlan(t *testing.T) {
	hello := buildHelloWithSNI("rr1---sn-abc.googlevideo.com")
	prefix, framed, offsets, ok := buildHRRDesyncPlan(hello)
	if !ok {
		t.Fatal("plan rejected valid hello")
	}
	if len(prefix) != 0 {
		t.Fatalf("unexpected prefix %d", len(prefix))
	}
	records := 0
	var payload []byte
	for off := 0; off < len(framed); {
		if off+5 > len(framed) || framed[off] != 0x16 || framed[off+1] != 0x03 {
			t.Fatalf("bad record header at %d", off)
		}
		rl := int(tlsU16(framed, off+3))
		if rl <= 0 || off+5+rl > len(framed) {
			t.Fatalf("bad record length at %d: %d", off, rl)
		}
		payload = append(payload, framed[off+5:off+5+rl]...)
		records++
		off += 5 + rl
	}
	if records < 2 {
		t.Fatalf("records = %d", records)
	}
	if !bytes.Equal(payload, hello[5:]) {
		t.Fatal("payload changed after split")
	}
	if len(offsets) == 0 || offsets[0] <= 0 {
		t.Fatalf("offsets = %v", offsets)
	}
	for i := 1; i < len(offsets); i++ {
		if offsets[i] <= offsets[i-1] || offsets[i] >= len(framed) {
			t.Fatalf("offsets not sorted: %v", offsets)
		}
	}
}

func TestHRRDesyncRejectsNonTLS(t *testing.T) {
	if _, _, _, ok := buildHRRDesyncPlan([]byte("GET / HTTP/1.1\r\n\r\n")); ok {
		t.Fatal("plain HTTP must not produce HRR plan")
	}
	if _, _, _, ok := buildHRRDesyncPlan(defaultFakeTLS); ok {
		t.Log("defaultFakeTLS had SNI, acceptable")
	}
}

func TestHRRConfigFlag(t *testing.T) {
	cfg, err := ParseConfig([]string{"--auto t,r", "--split 1+s", "--hrr"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(cfg.Groups) == 0 || !cfg.Groups[0].HRR {
		t.Fatal("--hrr flag not applied to group")
	}
}
