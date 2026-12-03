package wire

import (
	"bytes"
	"testing"
)

func TestFragmentRoundTrip(t *testing.T) {
	payload := bytes.Repeat([]byte{0x45}, 2000)
	frags, err := Split(7, TypeData, payload, MaxPayload)
	if err != nil {
		t.Fatal(err)
	}
	a := NewAssemblerSize(MaxPayload)
	var out []byte
	for _, f := range frags {
		b, err := f.Marshal()
		if err != nil {
			t.Fatal(err)
		}
		parsed, err := Parse(b)
		if err != nil {
			t.Fatal(err)
		}
		if p, ok := a.Add(parsed); ok {
			out = p
		}
	}
	if !bytes.Equal(out, payload) {
		t.Fatalf("mismatch: got %d want %d", len(out), len(payload))
	}
}

func TestDuplicateFragmentDropped(t *testing.T) {
	payload := bytes.Repeat([]byte{1}, 2000)
	frags, _ := Split(1, TypeData, payload, MaxPayload)
	a := NewAssemblerSize(MaxPayload)
	if _, ok := a.Add(frags[0]); ok {
		t.Fatal("should not complete")
	}
	if _, ok := a.Add(frags[0]); ok {
		t.Fatal("duplicate must not complete")
	}
}
