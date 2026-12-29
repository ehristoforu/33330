package leap

import "testing"

func TestObfs4ConfigValidate(t *testing.T) {
	valid := Obfs4Config{Listen: "127.0.0.1:19000", RemoteIP: "203.0.113.5", RemotePort: "443", Cert: "cert"}
	if err := valid.Validate(); err != nil {
		t.Fatalf("valid config rejected: %v", err)
	}
	cases := []Obfs4Config{
		{Listen: "", RemoteIP: "203.0.113.5", RemotePort: "443", Cert: "cert"},
		{Listen: "127.0.0.1:19000", RemoteIP: "", RemotePort: "443", Cert: "cert"},
		{Listen: "127.0.0.1:19000", RemoteIP: "203.0.113.5", RemotePort: "0", Cert: "cert"},
		{Listen: "127.0.0.1:19000", RemoteIP: "203.0.113.5", RemotePort: "70000", Cert: "cert"},
		{Listen: "127.0.0.1:19000", RemoteIP: "203.0.113.5", RemotePort: "443", Cert: ""},
	}
	for i, cfg := range cases {
		if err := cfg.Validate(); err == nil {
			t.Fatalf("case %d: invalid config accepted", i)
		}
	}
}
