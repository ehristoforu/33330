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

func TestProtonAwgTimingUAPI(t *testing.T) {
	key := base64.StdEncoding.EncodeToString(make([]byte, 32))
	cfg := Config{
		Endpoint:      "89.187.185.161:51820",
		PrivateKey:    key,
		PeerPublicKey: key,
		Awg: AwgParams{
			Jc:                     3,
			Jmin:                   40,
			Jmax:                   90,
			H1:                     1,
			H2:                     2,
			H3:                     3,
			H4:                     4,
			I1:                     "<b 0x01>",
			ContentPaddingAddition: "27-97",
			MaxHandshakeAttempts:   "18-26",
			KeepaliveTimeout:       "9-16",
			RejectAfterTime:        "171-196",
			RekeyAfterTime:         "116-131",
			RekeyTimeout:           "6-9",
			RandomTrailers:         true,
			DisableCookies:         true,
		},
	}
	if err := cfg.Validate(); err != nil {
		t.Fatal(err)
	}
	raw, err := cfg.ToUAPI()
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{
		"content_padding_addition=27-97\n",
		"max_handshake_attempts=18-26\n",
		"keepalive_timeout=9-16\n",
		"reject_after_time=171-196\n",
		"rekey_after_time=116-131\n",
		"rekey_timeout=6-9\n",
		"random_trailers=true\n",
		"disable_cookies=true\n",
	} {
		if !strings.Contains(raw, want) {
			t.Fatalf("missing %q in:\n%s", want, raw)
		}
	}
	cfg.Awg.RekeyTimeout = "9-6"
	if err := cfg.Validate(); err == nil {
		t.Fatal("expected reversed range error")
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

func TestReservedBindStampsInitiationAndTransport(t *testing.T) {
	b := &reservedBind{reserved: [3]byte{108, 125, 1}, enabled: true, h1: 1, h4: 4}
	initiation := make([]byte, initiationPacketSize)
	initiation[0] = 1
	got := b.stamp(initiation)
	if got[1] != 108 || got[2] != 125 || got[3] != 1 {
		t.Fatalf("initiation not stamped: %v", got[:4])
	}
	transport := make([]byte, 40)
	transport[0] = 4
	gotTransport := b.stamp(transport)
	if gotTransport[1] != 108 || gotTransport[2] != 125 || gotTransport[3] != 1 {
		t.Fatalf("transport not stamped: %v", gotTransport)
	}
	if transport[1] != 0 {
		t.Fatal("input mutated")
	}
	padded := make([]byte, 200)
	padded[16] = 1
	b2 := &reservedBind{reserved: [3]byte{7, 8, 9}, enabled: true, s1: 16, h1: 1, h4: 4}
	got2 := b2.stamp(padded)
	if got2[17] != 7 || got2[18] != 8 || got2[19] != 9 || got2[1] != 0 {
		t.Fatalf("padded initiation mismatch: %v", got2[:20])
	}
	cfg := Config{Awg: AwgParams{H1: 1, H2: 2, H3: 3, H4: 4}}
	cfg.Endpoints = []string{"162.159.192.1:500", " 162.159.192.2:1014 ", "162.159.192.1:500"}
	if got := cfg.endpointList(); len(got) != 2 || got[1] != "162.159.192.2:1014" {
		t.Fatalf("endpoint list: %v", got)
	}
}

func TestBuildStunDecoyShape(t *testing.T) {
	pkt := buildStunDecoy(0xDEADBEEFCAFE1234, 217)
	if len(pkt) != 216 {
		t.Fatalf("len=%d", len(pkt))
	}
	if pkt[0] != 0 || pkt[1] != 1 || pkt[4] != 0x21 || pkt[5] != 0x12 || pkt[6] != 0xA4 || pkt[7] != 0x42 {
		t.Fatalf("header=% x", pkt[:8])
	}
	small := buildStunDecoy(1, 10)
	if len(small) < 60 {
		t.Fatalf("small len=%d", len(small))
	}
	ap, err := resolveUDPEndpoint("162.159.192.1:500")
	if err != nil || ap.Port() != 500 || !ap.Addr().Is4() {
		t.Fatalf("endpoint=%v err=%v", ap, err)
	}
}
