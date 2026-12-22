package awgmode

import (
	"encoding/base64"
	"strings"
	"testing"
)

func TestStealthDecoyPackets(t *testing.T) {
	decoys := buildStealthDecoys("compact", 3, 40, 90, 0x1234567890ABCDEF)
	if len(decoys) != 4 {
		t.Fatalf("expected 3 junk + 1 quic, got %d", len(decoys))
	}
	for i := 0; i < 3; i++ {
		pkt := decoys[i]
		if len(pkt) < 40 || len(pkt) > 90 {
			t.Fatalf("junk %d length %d out of range", i, len(pkt))
		}
		if pkt[0] < 0x50 || pkt[0] > 0x5F {
			t.Fatalf("junk %d first byte %#x", i, pkt[0])
		}
		for _, b := range pkt[1:] {
			if b < 0x40 || b > 0x5F {
				t.Fatalf("junk %d byte %#x out of low-entropy range", i, b)
			}
		}
	}
	quic := decoys[3]
	if len(quic) != 96 || quic[0] != 0xC0 || quic[1] != 0 || quic[2] != 0 || quic[3] != 0 || quic[4] != 1 {
		t.Fatalf("bad quic header: % x", quic[:8])
	}
	if quic[23] != 0x00 || quic[24] != 0x40 || quic[25] != 0x46 {
		t.Fatalf("bad quic length field: % x", quic[23:26])
	}
	if quic[26] != 0x43 || quic[27] != 0x42 || quic[28] != 0x41 || quic[29] != 0x40 {
		t.Fatalf("bad quic padding: % x", quic[26:30])
	}
	dual := buildStealthDecoys("dual-dns", 0, 0, 0, 7)
	if len(dual) != 2 || dual[0][0] == 0 || len(dual[0]) != 32 || dual[1][0] != 0 || dual[1][4] != 0x21 {
		t.Fatalf("dual-dns decoys malformed: %d", len(dual))
	}
	off := buildStealthDecoys("off", 2, 40, 90, 11)
	if len(off) != 2 {
		t.Fatalf("off should keep junk only, got %d", len(off))
	}
}

func TestStealthUAPIHidesClientOnlyFields(t *testing.T) {
	key := base64.StdEncoding.EncodeToString(make([]byte, 32))
	cfg := Config{
		Endpoint:      "162.159.192.2:1014",
		PrivateKey:    key,
		PeerPublicKey: key,
		AwgStealth:    true,
		I1Preset:      "compact",
		Awg:           AwgParams{Jc: 3, Jmin: 40, Jmax: 90, H1: 1, H2: 2, H3: 3, H4: 4, I1: "<b 0x01>"},
	}
	raw, err := cfg.ToUAPI()
	if err != nil {
		t.Fatal(err)
	}
	for _, forbidden := range []string{"jc=", "jmin=", "jmax=", "i1="} {
		if strings.Contains(raw, forbidden) {
			t.Fatalf("stealth UAPI must not contain %q:\n%s", forbidden, raw)
		}
	}
	if !strings.Contains(raw, "h4=4\n") {
		t.Fatalf("headers missing in:\n%s", raw)
	}
	cfg.AwgStealth = false
	raw, err = cfg.ToUAPI()
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(raw, "jc=3\n") || !strings.Contains(raw, "i1=<b 0x01>\n") {
		t.Fatalf("custom AWG UAPI must keep jc/i1:\n%s", raw)
	}
}
