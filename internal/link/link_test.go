package link

import (
	"bytes"
	"compress/flate"
	"testing"

	"github.com/unitt/unitt/internal/config"
)

func TestRoundTrip(t *testing.T) {
	p := config.Profile{
		Name:     "Test",
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderVK,
		Invite:   "https://vk.com/call/join/abc",
		Server:   config.Server{Host: "1.2.3.4", Port: 56000, Password: "secret"},
	}
	s, err := Encode(p, "")
	if err != nil {
		t.Fatal(err)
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

func TestEncodePassphrase(t *testing.T) {
	p := config.Profile{Name: "x", Server: config.Server{Host: "h", Port: 1, Password: "p"}}
	s, err := Encode(p, "pass")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Decode(s); err == nil {
		t.Fatal("expected passphrase error")
	}
	got, err := DecodePass(s, "pass")
	if err != nil {
		t.Fatal(err)
	}
	if got.Server.Password != "p" {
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

// qWDTT пишет provider=teams; у нас это vk-teams и без ссылки на звонок.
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
