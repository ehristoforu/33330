// Package torvpn bridges an Android TUN fd to a local Tor SOCKS port using
// tun2socks (gVisor netstack). Tor itself runs in the app process; the core
// only moves packets.
package torvpn

import (
	"bufio"
	"context"
	"encoding/binary"
	"fmt"
	"io"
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
	relayAddr := relay.ln.Addr().String()
	go selfTest(relayAddr)
	go warmUp(relayAddr)
	go func() {
		t := time.NewTicker(30 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				stageStats()
			}
		}
	}()
	<-ctx.Done()
	engine.Stop()
	return nil
}

// warmUp прогревает цепочку Tor до первых запросов приложения: первое
// TCP-соединение строит схему и может занимать 10+ секунд, а резолвер Android
// ждёт ~5. Идём по имени — заодно проверяем, что Tor резолвит на выходе.
func warmUp(relayAddr string) {
	time.Sleep(200 * time.Millisecond)
	const host = "example.com"
	port := 80
	req := []byte{5, 1, 0, 3, byte(len(host))}
	req = append(req, host...)
	req = append(req, byte(port>>8), byte(port))
	if c, err := net.DialTimeout("tcp", relayAddr, 8*time.Second); err == nil {
		_ = c.SetDeadline(time.Now().Add(30 * time.Second))
		_, err = c.Write([]byte{5, 1, 0})
		if err == nil {
			g := make([]byte, 2)
			if _, err = io.ReadFull(c, g); err == nil {
				if _, err = c.Write(req); err == nil {
					rep := make([]byte, 10)
					if _, err = io.ReadFull(c, rep); err == nil && rep[1] != 0 {
						err = fmt.Errorf("rep=%d", rep[1])
					}
				}
			}
		}
		if err != nil {
			stage("warm|tcp|%s|%v", host, err)
		} else {
			stage("warm|tcp|%s|ok", host)
		}
		c.Close()
	} else {
		stage("warm|tcp|%s|%v", host, err)
	}
}

// buildDNSQuery собирает простой A-запрос: без EDNS, чтобы Tor DNSPort не
// ответил NOTIMP.
func buildDNSQuery(name string) []byte {
	id := uint16(time.Now().UnixNano())
	q := make([]byte, 12)
	binary.BigEndian.PutUint16(q[0:2], id)
	q[2] = 0x01                           // RD
	binary.BigEndian.PutUint16(q[4:6], 1) // QDCOUNT
	for _, label := range strings.Split(name, ".") {
		if len(label) == 0 || len(label) > 63 {
			continue
		}
		q = append(q, byte(len(label)))
		q = append(q, label...)
	}
	q = append(q, 0, 0, 1, 0, 1) // QTYPE=A, QCLASS=IN
	return q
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
