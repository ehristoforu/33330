package config

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestProfileDefaults(t *testing.T) {
	p := Profile{}
	p.Defaults()
	if p.Protocol != ProtocolQWDTT || p.Method != MethodRaw || p.Mode != ModeRaw {
		t.Fatalf("protocol/method/mode = %q/%q/%q", p.Protocol, p.Method, p.Mode)
	}
	if p.Carrier != CarrierTurn || p.Provider != ProviderVK || p.AuthMode != "account" {
		t.Fatalf("carrier/provider/auth = %q/%q/%q", p.Carrier, p.Provider, p.AuthMode)
	}
	if p.Obfs != "rtp-chacha" || p.Workers != 9 || p.MTU != 1280 {
		t.Fatalf("obfs/workers/mtu = %q/%d/%d", p.Obfs, p.Workers, p.MTU)
	}
	if p.Server.Port != 56000 || p.Server.RawPort != 56003 {
		t.Fatalf("ports = %d/%d", p.Server.Port, p.Server.RawPort)
	}
	if len(p.DNS) != 2 || p.DNS[0] != "1.1.1.1" || p.DNS[1] != "1.0.0.1" {
		t.Fatalf("dns = %v", p.DNS)
	}
}

func TestProfileDefaultsPreserveValuesAndChooseAuth(t *testing.T) {
	cases := []struct {
		provider string
		auth     string
	}{
		{ProviderVKAnon, "hashes"},
		{ProviderOK, "guest"},
		{ProviderJitsi, "room"},
		{ProviderVKTeams, "guest"},
		{ProviderMAX, "account"},
	}
	for _, tc := range cases {
		p := Profile{Provider: tc.provider}
		p.Defaults()
		if p.AuthMode != tc.auth {
			t.Fatalf("provider %q: auth = %q, want %q", tc.provider, p.AuthMode, tc.auth)
		}
	}

	p := Profile{
		Protocol: ProtocolCSQTT,
		Method:   MethodDTLS,
		Mode:     ModeSocks,
		Carrier:  CarrierDirect,
		Provider: ProviderManual,
		AuthMode: "hashes",
		Obfs:     "rtp-srtp",
		Workers:  32,
		MTU:      1300,
		DNS:      []string{"9.9.9.9"},
		Server:   Server{Port: 46000, RawPort: 46003},
	}
	p.Defaults()
	if p.Protocol != ProtocolCSQTT || p.Method != MethodDTLS || p.Mode != ModeSocks ||
		p.Carrier != CarrierDirect || p.Provider != ProviderManual || p.AuthMode != "hashes" ||
		p.Obfs != "rtp-srtp" || p.Workers != 32 || p.MTU != 1300 || p.DNS[0] != "9.9.9.9" ||
		p.Server.Port != 46000 || p.Server.RawPort != 46003 {
		t.Fatalf("defaults overwrote explicit values: %+v", p)
	}
}

func TestServerDefaultsValidateAndAccessPath(t *testing.T) {
	c := ServerConfig{}
	c.Defaults()
	if c.Version != 1 || c.Listen != "0.0.0.0:56000" || c.RawListen != "0.0.0.0:56003" ||
		c.Subnet != "10.77.0.0/16" || c.TunName != "framecraft0" || c.MTU != 1280 ||
		c.AccessFile != "access.json" || len(c.DNS) != 2 {
		t.Fatalf("unexpected defaults: %+v", c)
	}
	if err := c.Validate(); err != nil {
		t.Fatalf("defaults must validate: %v", err)
	}
	if got := c.AccessPath("/data"); got != "/data/access.json" {
		t.Fatalf("relative access path = %q", got)
	}
	c.AccessFile = "/etc/framecraft/access.json"
	if got := c.AccessPath("/data"); got != "/etc/framecraft/access.json" {
		t.Fatalf("absolute access path = %q", got)
	}

	badListen := c
	badListen.Listen = "bad"
	if err := badListen.Validate(); err == nil {
		t.Fatal("bad listen accepted")
	}
	badRaw := c
	badRaw.RawListen = "bad"
	if err := badRaw.Validate(); err == nil {
		t.Fatal("bad raw listen accepted")
	}
	badSubnet := c
	badSubnet.Subnet = "10.0.0.0/31"
	if err := badSubnet.Validate(); err == nil {
		t.Fatal("narrow subnet accepted")
	}
	badIPv6 := c
	badIPv6.Subnet = "fd00::/64"
	if err := badIPv6.Validate(); err == nil {
		t.Fatal("ipv6 subnet accepted")
	}
	badAccess := c
	badAccess.Access = []Access{{Label: "empty"}}
	if err := badAccess.Validate(); err == nil {
		t.Fatal("empty access password accepted")
	}
}

func TestLoadServerAndSave(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "server.json")
	raw := `{"listen":"127.0.0.1:6000","rawListen":"127.0.0.1:6001","subnet":"10.10.0.0/16","access":[{"id":"a","password":"pw"}]}`
	if err := os.WriteFile(path, []byte(raw), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadServer(path)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.Listen != "127.0.0.1:6000" || cfg.RawListen != "127.0.0.1:6001" ||
		cfg.Subnet != "10.10.0.0/16" || cfg.Version != 1 || cfg.MTU != 1280 || cfg.TunName != "framecraft0" {
		t.Fatalf("unexpected loaded config: %+v", cfg)
	}
	if len(cfg.Access) != 1 || cfg.Access[0].Password != "pw" {
		t.Fatalf("access = %+v", cfg.Access)
	}

	if _, err := LoadServer(filepath.Join(dir, "missing.json")); err == nil {
		t.Fatal("missing server config loaded")
	}
	if err := os.WriteFile(path, []byte("{"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := LoadServer(path); err == nil {
		t.Fatal("malformed server config loaded")
	}
	if err := os.WriteFile(path, []byte(`{"listen":"bad"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := LoadServer(path); err == nil {
		t.Fatal("invalid server config loaded")
	}

	out := filepath.Join(dir, "nested", "saved.json")
	if err := Save(out, map[string]string{"key": "value"}); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(out)
	if err != nil {
		t.Fatal(err)
	}
	var decoded map[string]string
	if err := json.Unmarshal(data, &decoded); err != nil {
		t.Fatal(err)
	}
	if decoded["key"] != "value" {
		t.Fatalf("saved json = %s", data)
	}
}

func TestParsePort(t *testing.T) {
	cases := []struct {
		in   string
		def  int
		want int
	}{
		{"", 443, 443},
		{"  ", 443, 443},
		{"8080", 443, 8080},
		{" 8080 ", 443, 8080},
		{"0", 443, 443},
		{"65536", 443, 443},
		{"-1", 443, 443},
		{"-1", 443, 443},
		{"abc", 443, 443},
		{"host:8443", 443, 8443},
		{"[2001:db8::1]:9443", 443, 9443},
		{"host:bad", 443, 443},
	}
	for _, tc := range cases {
		if got := ParsePort(tc.in, tc.def); got != tc.want {
			t.Fatalf("ParsePort(%q, %d) = %d, want %d", tc.in, tc.def, got, tc.want)
		}
	}
}
