package wgmode

import (
	"encoding/json"
	"strings"
	"testing"
)

const warpRegSample = `{"config":{"client_id":"abc","peers":[{"public_key":"PEERPUB=","endpoint":{"host":"engage.cloudflareclient.com:2408","v4":"162.159.192.1:2408","ports":[500,1701,2408,4500]}}],"interface":{"addresses":{"v4":"172.16.0.2","v6":"2606:4700:110:8a17::7e5a"},"dns":{"v4":"1.1.1.1","v6":"2606:4700:4700::1111"}}}}`

func TestWarpIniFromReg(t *testing.T) {
	var reg warpRegResponse
	if err := json.Unmarshal([]byte(warpRegSample), &reg); err != nil {
		t.Fatal(err)
	}
	ini := WarpIni("PRIV=", reg.Config)
	for _, want := range []string{
		"PrivateKey = PRIV=",
		"Address = 172.16.0.2/32, 2606:4700:110:8a17::7e5a/128",
		"PublicKey = PEERPUB=",
		"Endpoint = engage.cloudflareclient.com:2408",
		"AllowedIPs = 0.0.0.0/0, ::/0",
	} {
		if !strings.Contains(ini, want) {
			t.Fatalf("missing %q in\n%s", want, ini)
		}
	}
}
