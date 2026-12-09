package wgmode

import (
	"context"
	"net"
	"testing"
	"time"
)

// TestWarpAwgIpc проверяет, что amneziawg-go принимает все ключи ini.
func TestWarpAwgIpc(t *testing.T) {
	ini := `[Interface]
PrivateKey = Bxe+JzVm4wcPPS7rOMt+5Kcedy98berT7/NpsRmjsKQ=
Address = 172.16.0.2, 2606:4700:110:8a17:f2ee:fbc6:a7f1:7e5a
DNS = 1.1.1.1
MTU = 1280
Jc = 6
Jmin = 10
Jmax = 50
S1 = 0
S2 = 0
S3 = 0
S4 = 0
H1 = 1
H2 = 2
H3 = 3
H4 = 4
I1 = <b 0x1234abcd>
RekeyAfterTime = 100-120
RekeyTimeout = 3-7
RejectAfterTime = 180-240
KeepaliveTimeout = 20-30
MaxHandshakeAttempts = 5-10
RandomTrailers = off
DisableCookies = off

[Peer]
PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
AllowedIPs = 0.0.0.0/0, ::/0
Endpoint = compup.ahpc.fi:500
PersistentKeepalive = 25-35`
	cfg, err := ParseWGConfig(ini)
	if err != nil {
		t.Fatal(err)
	}
	peer, err := net.Dial("udp", "127.0.0.1:9")
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	relay, err := NewRelay(ctx, "127.0.0.1:9231", 1)
	if err != nil {
		t.Fatal(err)
	}
	defer relay.Close()
	relay.AddRaw(peer)
	if err := runDevice(ctx, relay, newMemTun(), cfg, t.Logf); err != nil {
		t.Fatalf("runDevice: %v", err)
	}
}
