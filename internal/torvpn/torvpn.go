// Package torvpn bridges an Android TUN fd to a local Tor SOCKS port using
// tun2socks (gVisor netstack). Tor itself runs in the app process; the core
// only moves packets.
package torvpn

import (
	"bufio"
	"context"
	"fmt"
	"net"
	"os"
	"strings"
	"time"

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
		LogLevel: "info",
	})
	engine.Start()
	go selfTest(relay.ln.Addr().String())
	<-ctx.Done()
	engine.Stop()
	return nil
}

// selfTest проверяет цепочку «релей -> Tor SOCKS -> интернет» без Android:
// HEAD-запрос к 1.1.1.1:80 через тот же локальный релей, что использует
// tun2socks. Результат — строкой в лог приложения.
func selfTest(relayAddr string) {
	stage := func(format string, args ...any) {
		fmt.Printf("STAGE|tor|selftest|"+format+"\n", args...)
	}
	c, err := net.DialTimeout("tcp", relayAddr, 10*time.Second)
	if err != nil {
		stage("dial relay: %v", err)
		return
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(25 * time.Second))
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		stage("greet: %v", err)
		return
	}
	g := make([]byte, 2)
	if _, err := c.Read(g); err != nil || g[0] != 5 || g[1] != 0 {
		stage("greet reply: %v %v", g, err)
		return
	}
	if _, err := c.Write([]byte{5, 1, 0, 1, 1, 1, 1, 1, 0, 80}); err != nil {
		stage("connect: %v", err)
		return
	}
	rep := make([]byte, 10)
	if _, err := c.Read(rep); err != nil {
		stage("connect reply: %v", err)
		return
	}
	if rep[1] != 0 {
		stage("connect refused: rep=%d", rep[1])
		return
	}
	if _, err := c.Write([]byte("HEAD / HTTP/1.0\r\nHost: one.one.one.one\r\n\r\n")); err != nil {
		stage("write: %v", err)
		return
	}
	line, err := bufio.NewReader(c).ReadString('\n')
	if err != nil {
		stage("read: %v", err)
		return
	}
	stage("ok %q", strings.TrimSpace(line))
}
