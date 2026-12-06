// Package torvpn bridges an Android TUN fd to Tor's SOCKS port using
// tun2socks (gVisor netstack). Tor itself runs in the app process; the core
// only moves packets.
package torvpn

import (
	"bufio"
	"context"
	"encoding/binary"
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/xjasonlyu/tun2socks/v2/engine"
	"github.com/xjasonlyu/tun2socks/v2/tunnel"
)

// Run serves tunFile until ctx is done. torSocks is Tor's SOCKS address.
// DNS не ходит в сеть: приложения получают фейковые адреса, а имена резолвит
// выходной узел Tor (см. torProxy).
func Run(ctx context.Context, tunFile *os.File, torSocks, torDNS string, mtu int) error {
	if torSocks == "" {
		torSocks = "127.0.0.1:9050"
	}
	// TUN в Kotlin создаётся с MTU 8500 (как hev в Orbot/8vpn); стек должен
	// видеть тот же размер, иначе gVisor режет пакеты больше своего буфера.
	mtu = 8500
	name := tunIfaceName(tunFile)
	if name == "" {
		return fmt.Errorf("fd %d не является TUN (VpnService передал не тот дескриптор)", tunFile.Fd())
	}
	p := &torProxy{socks: torSocks}
	engine.Insert(&engine.Key{
		Device:   fmt.Sprintf("fd://%d", tunFile.Fd()),
		Proxy:    "socks5://" + torSocks, // сразу перекрывается своим Dialer
		MTU:      mtu,
		LogLevel: "info",
	})
	engine.Start()
	// Свой Dialer: TCP напрямую в Tor по имени, UDP — только DNS.
	tunnel.T().SetDialer(p)
	stage("tun|ready|name=%s|fd=%d|mtu=%d", name, tunFile.Fd(), mtu)

	go selfTest(torSocks)
	go warmUp(torSocks)
	go probes(torSocks)
	go statsLoop(ctx, name)

	<-ctx.Done()
	engine.Stop()
	return nil
}

func statsLoop(ctx context.Context, tunName string) {
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			stageStats(tunName)
		}
	}
}

// selfTest проверяет «Tor SOCKS -> интернет» без Android: HEAD к 1.1.1.1:80.
// Результат — строкой в лог приложения.
func selfTest(torSocks string) {
	c, err := socksDial(torSocks, "1.1.1.1", 80, 30*time.Second)
	if err != nil {
		stage("selftest|%v", err)
		return
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(25 * time.Second))
	if _, err := c.Write([]byte("HEAD / HTTP/1.0\r\nHost: one.one.one.one\r\n\r\n")); err != nil {
		stage("selftest|write: %v", err)
		return
	}
	line, err := bufio.NewReader(c).ReadString('\n')
	if err != nil {
		stage("selftest|read: %v", err)
		return
	}
	stage("selftest|ok %q", strings.TrimSpace(line))
}

// warmUp прогревает схему Tor до первых запросов приложения — и заодно
// проверяет, что Tor резолвит имя на выходе.
func warmUp(torSocks string) {
	time.Sleep(200 * time.Millisecond)
	c, err := socksDial(torSocks, "example.com", 80, 60*time.Second)
	if err != nil {
		stage("warm|tcp|example.com|%v", err)
		return
	}
	c.Close()
	stage("warm|tcp|example.com|ok")

	ans, real := resolveDNS(torSocks, buildDNSQuery("example.com"))
	stage("warm|dns|real=%v|rcode=%d|len=%d", real, answerRCode(ans), len(ans))
}

// probes показывает, что именно Tor пускает: адрес против имени, порт 80
// против 443. Одна строка на цель в логе приложения.
func probes(torSocks string) {
	// После прогрева: не добавляем конкуренцию к первым запросам приложения.
	time.Sleep(3 * time.Second)
	for _, d := range []struct {
		host string
		port int
	}{
		{"1.1.1.1", 443},
		{"www.google.com", 443},
		{"1.1.1.1", 80},
	} {
		t0 := time.Now()
		c, err := socksDial(torSocks, d.host, d.port, 20*time.Second)
		if err != nil {
			stage("probe|%s:%d|fail|%v", d.host, d.port, err)
			continue
		}
		c.Close()
		stage("probe|%s:%d|ok|%dms", d.host, d.port, time.Since(t0).Milliseconds())
	}
}

// buildDNSQuery — простой A-запрос для прогрева резолва.
func buildDNSQuery(name string) []byte {
	q := make([]byte, 12)
	binary.BigEndian.PutUint16(q[0:2], uint16(time.Now().UnixNano()))
	q[2] = 0x01
	binary.BigEndian.PutUint16(q[4:6], 1)
	for _, label := range strings.Split(name, ".") {
		if len(label) == 0 || len(label) > 63 {
			continue
		}
		q = append(q, byte(len(label)))
		q = append(q, label...)
	}
	return append(q, 0, 0, 1, 0, 1)
}
