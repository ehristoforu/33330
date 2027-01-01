package link

import (
	"bytes"
	"compress/flate"
	"encoding/base64"
	"strings"
	"testing"

	"github.com/framecraft/framecraft/internal/config"
)

func TestRoundTrip(t *testing.T) {
	p := config.Profile{
		Name:     "Test",
		Protocol: config.ProtocolQWDTT,
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderVK,
		Invite:   "https://vk.com/call/join/abc",
		Server:   config.Server{Host: "1.2.3.4", Port: 56000, Password: "secret"},
	}
	s, err := Encode(p, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(s, "qwdtt://config?") {
		t.Fatalf("not a native qwdtt link: %s", s)
	}
	got, err := Decode(s)
	if err != nil {
		t.Fatal(err)
	}
	if got.Server.Host != p.Server.Host || got.Server.Password != p.Server.Password {
		t.Fatalf("roundtrip mismatch: %+v", got)
	}
}

func TestQwDTT(t *testing.T) {
	p, err := Decode("qwdtt://config?name=A&peer=1.2.3.4:56000&hashes=abc&workers=9&port=9000&pass=x")
	if err != nil {
		t.Fatal(err)
	}
	if p.Server.Host != "1.2.3.4" || p.Server.Password != "x" || p.Provider != config.ProviderVK {
		t.Fatalf("unexpected: %+v", p)
	}
	if p.AuthMode != "account" {
		t.Fatalf("auth mode: %+v", p.AuthMode)
	}
	if p.Server.RawPort != 56003 {
		t.Fatalf("raw port: %d", p.Server.RawPort)
	}
}

func TestWDTT(t *testing.T) {
	p, err := Decode("wdtt://1.2.3.4:56000:56001:9000:pw:hash")
	if err != nil {
		t.Fatal(err)
	}
	if p.Server.Port != 56000 || p.Invite != "hash" {
		t.Fatalf("unexpected: %+v", p)
	}
}

func TestEncodeCSQTT(t *testing.T) {
	p := config.Profile{
		Name:     "X",
		Protocol: config.ProtocolCSQTT,
		Server:   config.Server{Host: "1.2.3.4", Port: 46000, Password: "pw"},
	}
	s, err := Encode(p, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(s, "csqtt://connect?") {
		t.Fatalf("not a native csqtt link: %s", s)
	}
	got, err := Decode(s)
	if err != nil {
		t.Fatal(err)
	}
	if got.Server.Password != "pw" || got.Protocol != config.ProtocolCSQTT {
		t.Fatalf("unexpected: %+v", got)
	}
}

func TestEncodeWDTTPlus(t *testing.T) {
	p := config.Profile{
		Name:          "W",
		Protocol:      config.ProtocolWDTTPlus,
		Server:        config.Server{Host: "1.2.3.4", Port: 56000, Password: "pw"},
		CarrierConfig: `{"wg_port":56011,"local_port":9001}`,
	}
	s, err := Encode(p, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(s, "wdtt://connect?") {
		t.Fatalf("not a native wdtt link: %s", s)
	}
	got, err := Decode(s)
	if err != nil {
		t.Fatal(err)
	}
	if got.Protocol != config.ProtocolWDTTPlus || got.Server.Password != "pw" || got.Server.Host != "1.2.3.4" {
		t.Fatalf("unexpected: %+v", got)
	}
}

func TestEncodeMRTT(t *testing.T) {
	p := config.Profile{
		Name:     "M",
		Protocol: config.ProtocolMRTT,
		Server:   config.Server{Host: "1.2.3.4", Port: 46000, Password: "pw"},
	}
	s, err := Encode(p, "")
	if err != nil {
		t.Fatal(err)
	}
	got, err := Decode(s)
	if err != nil {
		t.Fatal(err)
	}
	if got.Protocol != config.ProtocolMRTT || got.Server.Password != "pw" {
		t.Fatalf("unexpected: %+v", got)
	}
}

func TestOpenFluxVyandex(t *testing.T) {
	raw := `{"name":"OF","secret":"s3cr3t","transports":[{"type":"vyandex","url":"wss://volga.example/x"}]}`
	var buf bytes.Buffer
	w, _ := flate.NewWriter(&buf, flate.BestCompression)
	_, _ = w.Write([]byte(raw))
	_ = w.Close()
	link := "openflux://v1/" + b64(buf.Bytes())
	p, err := Decode(link)
	if err != nil {
		t.Fatal(err)
	}
	if p.Carrier != config.CarrierYadocs || p.Room.URL != "wss://volga.example/x" {
		t.Fatalf("unexpected: %+v", p)
	}
	if p.Server.Password != "s3cr3t" {
		t.Fatalf("secret not mapped: %+v", p)
	}
}

func TestQwDTTTeamsProvider(t *testing.T) {
	p, err := Decode("qwdtt://config?name=Teams&peer=1.2.3.4:56000&pass=x&provider=teams")
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if p.Provider != config.ProviderVKTeams {
		t.Fatalf("provider = %q, want %q", p.Provider, config.ProviderVKTeams)
	}
	if p.AuthMode != "guest" {
		t.Fatalf("authMode = %q, want guest", p.AuthMode)
	}
	if p.Invite != "" {
		t.Fatalf("invite = %q, want пусто", p.Invite)
	}
}

func TestProtocolMethodFields(t *testing.T) {
	legacy, err := Decode("qwdtt://config?peer=1.2.3.4:56000&pass=x")
	if err != nil {
		t.Fatal(err)
	}
	if legacy.Protocol != config.ProtocolQWDTT || legacy.Method != config.MethodRaw {
		t.Fatalf("qwdtt protocol: %+v", legacy)
	}
	if _, ok := NormalizeProtocol("unknown"); ok {
		t.Fatal("unknown protocol must fail")
	}
	if m, ok := NormalizeMethod("WireGuard"); !ok || m != config.MethodWG {
		t.Fatalf("method alias: %v %v", m, ok)
	}
	if _, err := Decode("framecraft://v1/abc"); err == nil {
		t.Fatal("custom framecraft link must not be accepted")
	}
}

func TestEncodeToTSAndJorey(t *testing.T) {
	for _, tc := range []struct {
		protocol string
		scheme   string
	}{
		{config.ProtocolToTS, "tots://"},
		{config.ProtocolJorey, "jorey://"},
	} {
		raw := `{"version":1,"peer":"1.2.3.4"}`
		s, err := Encode(config.Profile{Protocol: tc.protocol, CarrierConfig: raw}, "")
		if err != nil {
			t.Fatalf("%s encode: %v", tc.protocol, err)
		}
		want := tc.scheme + base64.RawURLEncoding.EncodeToString([]byte(raw))
		if s != want {
			t.Fatalf("%s link = %q, want %q", tc.protocol, s, want)
		}
		for _, bad := range []string{"", "{", "not-json"} {
			if _, err := Encode(config.Profile{Protocol: tc.protocol, CarrierConfig: bad}, ""); err == nil {
				t.Fatalf("%s accepted configuration %q", tc.protocol, bad)
			}
		}
	}
}

func TestEncodeOpenFluxKeyOLCRTCAndSSTP(t *testing.T) {
	raw := `{"transport":"yandex","doc_url":"https://docs.example/doc","key_token":"key"}`
	s, err := Encode(config.Profile{Protocol: config.ProtocolOpenFluxK, CarrierConfig: raw}, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(s, "openflux://import?data=") {
		t.Fatalf("openflux key link = %q", s)
	}
	got, err := Decode(s)
	if err != nil {
		t.Fatal(err)
	}
	if got.Protocol != config.ProtocolOpenFluxK || got.Server.Host != "docs.example" || got.Server.Port != 443 || got.CarrierConfig != raw {
		t.Fatalf("decoded openflux key = %+v", got)
	}
	if _, err := Encode(config.Profile{Protocol: config.ProtocolOpenFluxK}, ""); err == nil {
		t.Fatal("empty openflux key config accepted")
	}

	olc, err := Encode(config.Profile{
		Protocol: config.ProtocolOLCRTC,
		Room:     config.RoomConfig{URL: "https://meet.example/room"},
		Server:   config.Server{Password: "pw"},
		Obfs:     "rtp-srtp",
		Name:     "Room",
	}, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(olc, "olcrtc://jitsi?vp8channel@") || !strings.Contains(olc, "#pw$Room") {
		t.Fatalf("olcrtc link = %q", olc)
	}
	if _, err := Encode(config.Profile{Protocol: config.ProtocolOLCRTC}, ""); err == nil {
		t.Fatal("olcrtc without room accepted")
	}

	sstp, err := Encode(config.Profile{
		Protocol: config.ProtocolSSTP,
		Server:   config.Server{Host: "vpn.example", Port: 443},
		TurnUser: "user",
		TurnPass: "pass",
		Name:     "SSTP",
	}, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(sstp, "sstp://user:pass@vpn.example:443") || !strings.HasSuffix(sstp, "#SSTP") {
		t.Fatalf("sstp link = %q", sstp)
	}
}
