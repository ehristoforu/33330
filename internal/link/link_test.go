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

func TestDecodeProvidersAndLinks(t *testing.T) {
	vk, err := Decode("https://vk.com/call/join/abcdef")
	if err != nil {
		t.Fatal(err)
	}
	if vk.Provider != config.ProviderVK || vk.Carrier != config.CarrierTurn || vk.Invite != "https://vk.com/call/join/abcdef" || vk.AuthMode != "account" {
		t.Fatalf("vk link = %+v", vk)
	}

	ok, err := Decode("https://ok.ru/joincall/token")
	if err != nil {
		t.Fatal(err)
	}
	if ok.Provider != config.ProviderOK || ok.AuthMode != "guest" || ok.Invite != "https://ok.ru/joincall/token" {
		t.Fatalf("ok link = %+v", ok)
	}

	tm, err := Decode("https://telemost.yandex.ru/j/12345")
	if err != nil {
		t.Fatal(err)
	}
	if tm.Carrier != config.CarrierTelemost || tm.Room.URL != "https://telemost.yandex.ru/j/12345" || tm.Provider != config.ProviderVK {
		t.Fatalf("telemost link = %+v", tm)
	}

	cs, err := Decode("csqtt://connect?v=2&host=1.2.3.4&peer=46000&password=pw&name=CS&prefer_teams=1")
	if err != nil {
		t.Fatal(err)
	}
	if cs.Protocol != config.ProtocolCSQTT || cs.Provider != config.ProviderVKTeams || cs.AuthMode != "guest" ||
		cs.Server.Host != "1.2.3.4" || cs.Server.Port != 46000 || cs.Name != "CS" || cs.Server.Password != "pw" {
		t.Fatalf("csqtt link = %+v", cs)
	}
	if _, err := Decode("csqtt://connect?v=1&host=1.2.3.4"); err == nil {
		t.Fatal("unsupported csqtt version accepted")
	}
	if _, err := Decode("csqtt://connect?host="); err == nil {
		t.Fatal("csqtt without host accepted")
	}

	telemost, err := Decode("olcrtc://telemost?vp8channel@room123#secret$Call")
	if err != nil {
		t.Fatal(err)
	}
	if telemost.Protocol != config.ProtocolOLCRTC || telemost.Carrier != config.CarrierTelemost ||
		telemost.Room.RoomID != "room123" || telemost.Room.URL != "https://telemost.yandex.ru/j/room123" ||
		telemost.Obfs != "rtp-srtp" || telemost.Server.Password != "secret" {
		t.Fatalf("olcrtc telemost link = %+v", telemost)
	}

	ftRaw := `{"name":"FT","peer":"1.2.3.4:56000","provider":"vk","vk":"abcdef","password":"pw"}`
	ft, err := Decode("freeturn://" + base64.RawURLEncoding.EncodeToString([]byte(ftRaw)))
	if err != nil {
		t.Fatal(err)
	}
	if ft.Name != "FT" || ft.Server.Host != "1.2.3.4" || ft.Server.Port != 56000 || ft.Invite != "abcdef" ||
		ft.Carrier != config.CarrierTurn || ft.Provider != config.ProviderVKAnon || ft.AuthMode != "hashes" {
		t.Fatalf("freeturn link = %+v", ft)
	}

	q, err := Decode("qwdtt:config?name=Legacy&peer=1.2.3.4:56000&pass=x")
	if err != nil {
		t.Fatal(err)
	}
	if q.Protocol != config.ProtocolQWDTT || q.Server.Host != "1.2.3.4" || q.Server.Password != "x" {
		t.Fatalf("qwdtt legacy link = %+v", q)
	}

	if _, err := Decode("wdtt://bad"); err == nil {
		t.Fatal("short legacy wdtt link accepted")
	}
	if _, err := Decode("mrtt://invalid"); err == nil {
		t.Fatal("invalid mrtt link accepted")
	}
	if _, err := Decode("https://example.com/not-a-link"); err == nil {
		t.Fatal("random URL accepted")
	}
}

func TestProtocolCatalogAndHelpers(t *testing.T) {
	protocols := Protocols()
	joined := "|" + strings.Join(protocols, "|") + "|"
	for _, p := range []string{config.ProtocolQWDTT, config.ProtocolCSQTT, config.ProtocolJorey, config.ProtocolToTS, config.ProtocolOpenFluxK, config.ProtocolSSTP} {
		if !strings.Contains(joined, "|"+p+"|") {
			t.Fatalf("Protocols missing %q: %v", p, protocols)
		}
	}
	protocols[0] = "mutated"
	if Protocols()[0] == "mutated" {
		t.Fatal("Protocols returned internal slice")
	}
	methods := Methods()
	if len(methods) == 0 || methods[0] != config.MethodRaw {
		t.Fatalf("Methods = %v", methods)
	}
	methods[0] = "mutated"
	if Methods()[0] == "mutated" {
		t.Fatal("Methods returned internal slice")
	}

	for in, want := range map[string]string{
		"": "qwdtt", "QWDTT": config.ProtocolQWDTT, "wdtt": config.ProtocolQWDTT, "qw": config.ProtocolQWDTT,
		"CSQTT": config.ProtocolCSQTT, "jorey": config.ProtocolJorey, "TOTS": config.ProtocolToTS,
		"open-flux": config.ProtocolOpenFlux, "ofx": config.ProtocolOpenFlux, "olc": config.ProtocolOLCRTC,
	} {
		got, ok := NormalizeProtocol(in)
		if !ok || got != want {
			t.Fatalf("NormalizeProtocol(%q) = %q, %v", in, got, ok)
		}
	}
	if _, ok := NormalizeProtocol("unknown"); ok {
		t.Fatal("unknown protocol normalized")
	}
	if got := DefaultMethod(config.ProtocolJorey); got != config.MethodRaw {
		t.Fatalf("DefaultMethod jorey = %q", got)
	}
	if got := DefaultMethod(config.ProtocolOLCRTC); got != config.MethodTurn {
		t.Fatalf("DefaultMethod olcrtc = %q", got)
	}
	if got := DefaultMethod("unknown"); got != config.MethodRaw {
		t.Fatalf("DefaultMethod unknown = %q", got)
	}
	for in, want := range map[string]string{
		"": "qwdtt", "qwdtt:": config.ProtocolQWDTT, "WDTT://": config.ProtocolQWDTT,
		"csqtt://": config.ProtocolCSQTT, "openflux://": config.ProtocolOpenFlux, "unknown": config.ProtocolQWDTT,
	} {
		if got := ProtocolForScheme(in); got != want {
			t.Fatalf("ProtocolForScheme(%q) = %q, want %q", in, got, want)
		}
	}

	for in, want := range map[string]string{
		"": config.MethodRaw, "wireguard": config.MethodWG, "udp-wg": config.MethodWG,
		"socks5": config.MethodSocks, "tls": config.MethodWS, "wss": config.MethodWS,
		"datachannel": config.MethodWebRTC, "https": config.MethodS3,
	} {
		got, ok := NormalizeMethod(in)
		if !ok || got != want {
			t.Fatalf("NormalizeMethod(%q) = %q, %v", in, got, ok)
		}
	}
	if _, ok := NormalizeMethod("unknown"); ok {
		t.Fatal("unknown method normalized")
	}

	p := config.Profile{Protocol: "TOTS", Method: "bad"}
	ApplyProtocol(&p, "jorey", "")
	if p.Protocol != config.ProtocolJorey || p.Method != config.MethodRaw || p.Carrier != config.CarrierTurn {
		t.Fatalf("ApplyProtocol = %+v", p)
	}
	q := config.Profile{}
	ApplyProtocol(&q, "unknown", "unknown")
	if q.Protocol != config.ProtocolQWDTT || q.Method != config.MethodRaw {
		t.Fatalf("ApplyProtocol fallback = %+v", q)
	}
}

func TestLegacyHelpers(t *testing.T) {
	if host, port := splitPeer("[2001:db8::1]:443", 56000); host != "2001:db8::1" || port != 443 {
		t.Fatalf("splitPeer ipv6 = %q/%d", host, port)
	}
	if host, port := splitPeer("example.com", 56000); host != "example.com" || port != 56000 {
		t.Fatalf("splitPeer host = %q/%d", host, port)
	}
	if host, port := splitPeer("", 56000); host != "" || port != 56000 {
		t.Fatalf("splitPeer empty = %q/%d", host, port)
	}
	if got := atoi("443", 80); got != 443 {
		t.Fatalf("atoi = %d", got)
	}
	if got := atoi("70000", 80); got != 80 {
		t.Fatalf("atoi high = %d", got)
	}
	if got := first("", "x", "y"); got != "x" {
		t.Fatalf("first = %q", got)
	}
	if got := first("", ""); got != "" {
		t.Fatalf("first empty = %q", got)
	}
}
