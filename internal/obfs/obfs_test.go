package obfs

import (
	"bytes"
	"encoding/hex"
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

// TestDeriveKeyFamilies — wire-совместимость с examples: одна и та же
// конструкция HKDF-SHA256(salt, password, "rtp-obfs/chacha20poly1305").
// Вектор csqtt сверен с known_wire_vector из csqtt/rust-client/wrap.rs.
func TestDeriveKeyFamilies(t *testing.T) {
	vectors := map[string]string{
		SaltWDTT:  "b9bc153300260e729af6479b31b181284261199ea2644c94f4571fd4d3cd8bc7",
		SaltMRTT:  "ff7286eb2ed5e87ff493691f7bf5773152f21000778afec88cd02eac8d635c95",
		SaltCSQTT: "aa77380e1203f9e02b705efd192b19020c011619af3d70b03e70c13658e373f4",
		SaltUnitt: "00b5e4814616eaf2c3446a4daf38b97b4ff1c131fbda7f829211d38c89f37976",
	}
	for salt, want := range vectors {
		got := hex.EncodeToString(DeriveKey("test-password", salt))
		if got != want {
			t.Fatalf("salt %q: got %s want %s", salt, got, want)
		}
	}
	if got := SaltFor(""); got != SaltWDTT {
		t.Fatalf("default salt = %q, want WDTT", got)
	}
}
