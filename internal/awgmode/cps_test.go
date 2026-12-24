package awgmode

import (
	"bytes"
	"strings"
	"testing"
)

func TestExpandCPS(t *testing.T) {
	pkt, err := ExpandCPS("<b 0x16030100ff> <r 4> <c> <t> <z 2>", 99)
	if err != nil {
		t.Fatalf("expand: %v", err)
	}
	if len(pkt) != 5+4+4+4+2 {
		t.Fatalf("len = %d", len(pkt))
	}
	if !bytes.Equal(pkt[:5], []byte{0x16, 0x03, 0x01, 0x00, 0xff}) {
		t.Fatalf("literal = % x", pkt[:5])
	}
	again, err := ExpandCPS("<b 0x16030100ff> <r 4> <c> <t> <z 2>", 99)
	if err != nil || !bytes.Equal(pkt, again) {
		t.Fatalf("not deterministic: %v", err)
	}
	other, _ := ExpandCPS("<b 0x16030100ff> <r 4> <c> <t> <z 2>", 100)
	if bytes.Equal(pkt[5:9], other[5:9]) {
		t.Fatal("random part must depend on seed")
	}
	if pkt[len(pkt)-2] != 0 || pkt[len(pkt)-1] != 0 {
		t.Fatal("padding missing")
	}
}

func TestExpandCPSLiteralForms(t *testing.T) {
	pkt, err := ExpandCPS("<b 1 2 0x03> <b 0x0a0b>", 1)
	if err != nil {
		t.Fatalf("expand: %v", err)
	}
	if !bytes.Equal(pkt, []byte{1, 2, 3, 0x0a, 0x0b}) {
		t.Fatalf("pkt = % x", pkt)
	}
}

func TestValidateCPSRejectsBadSpecs(t *testing.T) {
	bad := []string{"<b 0x01", "<x 4>", "<b 0x1ff>", "<r>", "<r abc>", "<b 0xzz>", "plain"}
	for _, spec := range bad {
		if err := ValidateCPS(spec); err == nil {
			t.Fatalf("expected error for %q", spec)
		}
	}
	if err := ValidateCPS("  "); err != nil {
		t.Fatalf("empty spec must pass: %v", err)
	}
	long := "<r " + strings.Repeat("9", 1) + ">"
	_ = long
	if _, err := ExpandCPS("<z 1281>", 1); err == nil {
		t.Fatal("oversize cps must fail")
	}
}

func TestConfigValidatesCPSAndBuildsDecoys(t *testing.T) {
	specs := []string{"<b 0x1603010200> <r 6>", "", "<c> <z 4>"}
	decoys := buildCustomDecoys(specs, 7)
	if len(decoys) != 2 || len(decoys[0]) != 11 || len(decoys[1]) != 8 {
		t.Fatalf("decoys: %d", len(decoys))
	}
}
