package main

import "testing"

const warpPreset = `[Interface]
PrivateKey = Bxe+JzVm4wcPPS7rOMt+5Kcedy98berT7/NpsRmjsKQ=
Address = 172.16.0.2/32
DNS = 77.88.8.8, 77.88.8.1
MTU = 1280

[Peer]
PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
AllowedIPs = 0.0.0.0/0
Endpoint = compup.ahpc.fi:500
PersistentKeepalive = 25`

func TestWarpPeerFromPreset(t *testing.T) {
	host, port, err := warpPeer(warpPreset)
	if err != nil {
		t.Fatalf("warpPeer: %v", err)
	}
	if host != "compup.ahpc.fi" || port != 500 {
		t.Fatalf("got %s:%d", host, port)
	}
}

func TestWarpPeerRejectsBrokenConfig(t *testing.T) {
	if _, _, err := warpPeer("not an ini"); err == nil {
		t.Fatal("expected error for incomplete config")
	}
	if _, _, err := warpPeer("[Interface]\nPrivateKey = a\nAddress = 1.2.3.4/32\n[Peer]\nPublicKey = b"); err == nil {
		t.Fatal("expected error for missing endpoint")
	}
}
