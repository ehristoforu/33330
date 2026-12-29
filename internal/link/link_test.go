package link

import (
	"bytes"
	"compress/flate"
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
