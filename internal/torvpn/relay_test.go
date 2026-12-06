package torvpn

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"strings"
	"testing"
	"time"
)

// fakeTor — минимальный Tor SOCKS: CONNECT на порт 53 отвечает DNS-over-TCP,
// остальные — эхом. Так релей проверяется без настоящего Tor.
func fakeTor(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go fakeTorConn(c)
		}
	}()
	return ln.Addr().String()
}

func fakeTorConn(c net.Conn) {
	defer c.Close()
	h := make([]byte, 2)
	if _, err := io.ReadFull(c, h); err != nil {
		return
	}
	if _, err := io.CopyN(io.Discard, c, int64(h[1])); err != nil {
		return
	}
	if _, err := c.Write([]byte{5, 0}); err != nil {
		return
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(c, req); err != nil {
		return
	}
	port, ok := readDest(c, req[3])
	if !ok {
		return
	}
	if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	if req[1] != 1 {
		return
	}
	if port == 53 {
		serveFakeDNS(c)
		return
	}
	_, _ = io.Copy(c, c)
}

func readDest(c net.Conn, atyp byte) (int, bool) {
	switch atyp {
	case 1:
		_, _ = io.CopyN(io.Discard, c, 4)
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return 0, false
		}
		_, _ = io.CopyN(io.Discard, c, int64(l[0]))
	case 4:
		_, _ = io.CopyN(io.Discard, c, 16)
	default:
		return 0, false
	}
	p := make([]byte, 2)
	if _, err := io.ReadFull(c, p); err != nil {
		return 0, false
	}
	return int(binary.BigEndian.Uint16(p)), true
}

func serveFakeDNS(c net.Conn) {
	for {
		l := make([]byte, 2)
		if _, err := io.ReadFull(c, l); err != nil {
			return
		}
		q := make([]byte, binary.BigEndian.Uint16(l))
		if _, err := io.ReadFull(c, q); err != nil {
			return
		}
		ans := append([]byte(nil), q...)
		ans[2] |= 0x80 // QR
		ans[3] &= 0xf0 // rcode 0
		out := make([]byte, 2+len(ans))
		binary.BigEndian.PutUint16(out, uint16(len(ans)))
		copy(out[2:], ans)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

// udpDNSRoundTrip проходит путь приложения: UDP ASSOCIATE, DNS-запрос,
// ответ с тем же ID и вопросом.
func udpDNSRoundTrip(t *testing.T, relayAddr string) []byte {
	t.Helper()
	c, err := net.DialTimeout("tcp", relayAddr, 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		t.Fatal(err)
	}
	g := make([]byte, 2)
	if _, err := io.ReadFull(c, g); err != nil {
		t.Fatal(err)
	}
	if _, err := c.Write([]byte{5, 3, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		t.Fatal(err)
	}
	rep := make([]byte, 10)
	if _, err := io.ReadFull(c, rep); err != nil {
		t.Fatal(err)
	}
	if rep[1] != 0 {
		t.Fatalf("UDP ASSOCIATE rep=%d", rep[1])
	}
	relayUDP := &net.UDPAddr{IP: net.IP(rep[4:8]), Port: int(binary.BigEndian.Uint16(rep[8:10]))}

	uc, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer uc.Close()
	_ = uc.SetDeadline(time.Now().Add(10 * time.Second))

	q := buildDNSQuery("example.com")
	packet := append([]byte{0, 0, 0, 1, 10, 0, 0, 1, 0, 53}, q...)
	if _, err := uc.WriteToUDP(packet, relayUDP); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 65535)
	n, _, err := uc.ReadFromUDP(buf)
	if err != nil {
		t.Fatalf("нет ответа на DNS: %v", err)
	}
	payload, _, tail, ok := parseUDPHeader(buf[:n])
	if !ok {
		t.Fatalf("битый UDP-ответ: % x", buf[:n])
	}
	if got := binary.BigEndian.Uint16(tail[len(tail)-2:]); got != 53 {
		t.Fatalf("порт ответа = %d", got)
	}
	if len(payload) < 12 {
		t.Fatalf("короткий DNS-ответ: %d", len(payload))
	}
	if payload[0] != q[0] || payload[1] != q[1] {
		t.Fatalf("ID не совпал")
	}
	return payload
}

func TestRelayUDPDNS(t *testing.T) {
	tor := fakeTor(t)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r, err := startRelay(ctx, "127.0.0.1:0", tor, "127.0.0.1:1") // DNSPort заведомо мёртв
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()

	ans := udpDNSRoundTrip(t, r.ln.Addr().String())
	if rc := answerRCode(ans); rc != 0 {
		t.Fatalf("rcode = %d", rc)
	}
}

func TestRelayTCPConnect(t *testing.T) {
	tor := fakeTor(t)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r, err := startRelay(ctx, "127.0.0.1:0", tor, "127.0.0.1:1")
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()

	c, err := net.Dial("tcp", r.ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))
	_, _ = c.Write([]byte{5, 1, 0})
	if g := make([]byte, 2); func() bool { _, err := io.ReadFull(c, g); return err == nil }() {
	} else {
		t.Fatal("нет приветствия")
	}
	if _, err := c.Write([]byte{5, 1, 0, 1, 9, 9, 9, 9, 0, 80}); err != nil {
		t.Fatal(err)
	}
	rep := make([]byte, 10)
	if _, err := io.ReadFull(c, rep); err != nil {
		t.Fatal(err)
	}
	if rep[1] != 0 {
		t.Fatalf("CONNECT rep=%d", rep[1])
	}
	if _, err := c.Write([]byte("ping")); err != nil {
		t.Fatal(err)
	}
	echo := make([]byte, 4)
	if _, err := io.ReadFull(c, echo); err != nil {
		t.Fatalf("эхо не пришло: %v", err)
	}
	if string(echo) != "ping" {
		t.Fatalf("эхо = %q", echo)
	}
}

func TestDNSUtils(t *testing.T) {
	q := buildDNSQuery("a.bc")
	if got := dnsQName(q); got != "a.bc" {
		t.Fatalf("qname = %q", got)
	}
	if end := questionEnd(q); end != len(q) {
		t.Fatalf("questionEnd = %d, len = %d", end, len(q))
	}
	sf := servfail(q)
	if binary.BigEndian.Uint16(sf[:2]) != binary.BigEndian.Uint16(q[:2]) {
		t.Fatal("SERVFAIL потерял ID")
	}
	if rc := answerRCode(sf); rc != 2 {
		t.Fatalf("rcode = %d", rc)
	}
	if binary.BigEndian.Uint16(sf[4:6]) != 1 || len(sf) != len(q) {
		t.Fatalf("SERVFAIL без вопроса: % x", sf)
	}
	if answerUsable(q, sf) {
		t.Fatal("SERVFAIL признан годным ответом")
	}
	nx := nxdomain(q)
	if rc := answerRCode(nx); rc != 3 {
		t.Fatalf("nxdomain rcode = %d", rc)
	}
	if binary.BigEndian.Uint16(nx[:2]) != binary.BigEndian.Uint16(q[:2]) {
		t.Fatal("NXDOMAIN потерял ID")
	}
	ddr := buildDNSQuery("_dns.resolver.arpa")
	if !strings.EqualFold(dnsQName(ddr), "_dns.resolver.arpa") {
		t.Fatalf("qname DDR = %q", dnsQName(ddr))
	}
}
