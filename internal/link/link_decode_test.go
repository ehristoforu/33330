package link

import (
	"encoding/base64"
	"strings"
	"testing"

	"github.com/framecraft/framecraft/internal/config"
)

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
