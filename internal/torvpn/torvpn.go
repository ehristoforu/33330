// Package torvpn bridges an Android TUN fd to a local Tor SOCKS port using
// tun2socks (gVisor netstack). Tor itself runs in the app process; the core
// only moves packets.
package torvpn

import (
	"context"
	"fmt"
	"os"

	"github.com/xjasonlyu/tun2socks/v2/engine"
)

// Run serves tunFile until ctx is done. torSocks is Tor's SOCKS (9050),
// torDNS is Tor's DNSPort (5353). tun2socks talks to our local relay, which
// forwards TCP to Tor and DNS to DNSPort.
func Run(ctx context.Context, tunFile *os.File, torSocks, torDNS string, mtu int) error {
	if torSocks == "" {
		torSocks = "127.0.0.1:9050"
	}
	if torDNS == "" {
		torDNS = "127.0.0.1:5353"
	}
	if mtu < 1280 {
		mtu = 1280
	}
	relay, err := startRelay(ctx, "127.0.0.1:0", torSocks, torDNS)
	if err != nil {
		return err
	}
	defer relay.Close()
	engine.Insert(&engine.Key{
		Device:   fmt.Sprintf("fd://%d", tunFile.Fd()),
		Proxy:    "socks5://" + relay.ln.Addr().String(),
		MTU:      mtu,
		LogLevel: "warn",
	})
	engine.Start()
	<-ctx.Done()
	engine.Stop()
	return nil
}
