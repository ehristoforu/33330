package awgmode

import (
	"encoding/base64"
	"strings"
	"testing"
)

func TestConfigValidateAndUAPI(t *testing.T) {
	key := base64.StdEncoding.EncodeToString(make([]byte, 32))
	cfg := Config{
		Endpoint:      "engage.cloudflareclient.com:2408",
		PrivateKey:    key,
		PeerPublicKey: key,
		Reserved:      []int{1, 2, 3},
		Awg:           AwgParams{Jc: 4, Jmin: 40, Jmax: 70, S1: 20, S2: 20, H1: 1, H2: 2, H3: 3, H4: 4, I1: "<b 0x01>"},
	}
	if err := cfg.Validate(); err != nil {
		t.Fatal(err)
	}
	raw, err := cfg.ToUAPI()
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"jc=4\n", "jmin=40\n", "jmax=70\n", "s1=20\n", "h4=4\n", "i1=<b 0x01>\n", "allowed_ip=0.0.0.0/0\n"} {
		if !strings.Contains(raw, want) {
			t.Fatalf("missing %q in:\n%s", want, raw)
		}
	}
	if cfg.ReservedBytes() != [3]byte{1, 2, 3} || !cfg.HasReserved() {
		t.Fatal("reserved mismatch")
	}
	bad := cfg
	bad.Reserved = []int{1, 2}
	if err := bad.Validate(); err == nil {
		t.Fatal("expected reserved error")
	}
}

func TestStampReservedPacket(t *testing.T) {
	pkt := []byte{1, 0, 0, 0, 9, 9}
	out := stampReservedPacket(pkt, [3]byte{7, 8, 9})
	if pkt[1] != 0 {
		t.Fatal("input mutated")
	}
	if out[1] != 7 || out[2] != 8 || out[3] != 9 {
		t.Fatalf("stamp mismatch: %v", out)
	}
	data := []byte{4, 0, 0, 0, 1}
	if got := stampReservedPacket(data, [3]byte{7, 8, 9}); got[1] != 0 {
		t.Fatal("non-initiation packet must stay unchanged")
	}
}
