package torvpn

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"testing"
	"time"

	M "github.com/xjasonlyu/tun2socks/v2/metadata"
)

// fakeTor — минимальный Tor SOCKS: запоминает имя из CONNECT и эхом отвечает.
func fakeTor(t *testing.T) (addr string, gotName chan string) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	gotName = make(chan string, 8)
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				h := make([]byte, 2)
				if _, err := io.ReadFull(c, h); err != nil {
					return
				}
				_, _ = io.CopyN(io.Discard, c, int64(h[1]))
				_, _ = c.Write([]byte{5, 0})
				req := make([]byte, 4)
				if _, err := io.ReadFull(c, req); err != nil {
					return
				}
				name, port, ok := readDestName(c, req[3])
				if !ok {
					return
				}
				gotName <- name
				_, _ = c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0})
				if port == 53 {
					serveFakeDNSTCP(c)
					return
				}
				_, _ = io.Copy(c, c)
			}(c)
		}
	}()
	return ln.Addr().String(), gotName
}

func readDestName(c net.Conn, atyp byte) (string, int, bool) {
	switch atyp {
	case 1:
		b := make([]byte, 6)
		if _, err := io.ReadFull(c, b); err != nil {
			return "", 0, false
		}
		return net.IP(b[:4]).String(), int(binary.BigEndian.Uint16(b[4:])), true
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return "", 0, false
		}
		b := make([]byte, int(l[0])+2)
		if _, err := io.ReadFull(c, b); err != nil {
			return "", 0, false
		}
		return string(b[:int(l[0])]), int(binary.BigEndian.Uint16(b[int(l[0]):])), true
	case 4:
		b := make([]byte, 18)
		if _, err := io.ReadFull(c, b); err != nil {
			return "", 0, false
		}
		return "v6", int(binary.BigEndian.Uint16(b[16:])), true
	}
	return "", 0, false
}

// serveFakeDNSTCP отвечает DNS-over-TCP: то же облако, но с одним A-адресом.
func serveFakeDNSTCP(c net.Conn) {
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
		ans[2] |= 0x80
		ans[3] &= 0xf0
		out := make([]byte, 2+len(ans))
		binary.BigEndian.PutUint16(out, uint16(len(ans)))
		copy(out[2:], ans)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

func ipFromTail(b []byte) netip.Addr {
	return netip.AddrFrom4([4]byte{b[len(b)-4], b[len(b)-3], b[len(b)-2], b[len(b)-1]})
}

func dnsQueryExample() []byte {
	q := []byte{0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0}
	q = append(q, 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 3, 'c', 'o', 'm', 0)
	q = append(q, 0, 1, 0, 1)
	return q
}

func TestFakeAnswerA(t *testing.T) {
	q := dnsQueryExample()
	got := fakeAnswer(q)
	if got[0] != 0x12 || got[1] != 0x34 {
		t.Fatalf("ID изменён: %x", got[:2])
	}
	if answerRCode(got) != 0 {
		t.Fatalf("RCODE=%d", answerRCode(got))
	}
	if binary.BigEndian.Uint16(got[6:8]) != 1 {
		t.Fatal("нет ANCOUNT")
	}
	ip := ipFromTail(got)
	if ip.As4()[0] != 100 || ip.As4()[1] < 64 || ip.As4()[1] > 127 {
		t.Fatalf("адрес вне 100.64.0.0/10: %v", ip)
	}
	name, inFake, known := fakeAddr(ip)
	if !inFake || !known || name != "example.com" {
		t.Fatalf("fakeAddr = %q %v %v", name, inFake, known)
	}
	if again := fakeAnswer(q)[len(got)-4:]; !ipFromTail(append(again, 0, 0, 0, 0)).IsValid() {
		t.Fatal("повторный ответ невалиден")
	}
}

func TestFakeAnswerAAAA(t *testing.T) {
	q := dnsQueryExample()
	q[len(q)-3] = 28 // QTYPE = AAAA
	got := fakeAnswer(q)
	if answerRCode(got) != 0 || binary.BigEndian.Uint16(got[6:8]) != 0 {
		t.Fatalf("AAAA должен получать NODATA: rcode=%d an=%d", answerRCode(got), binary.BigEndian.Uint16(got[6:8]))
	}
}

func TestDestHost(t *testing.T) {
	q := dnsQueryExample()
	ans := fakeAnswer(q)
	ip := ipFromTail(ans)
	m := &M.Metadata{Network: M.TCP, DstIP: ip, DstPort: 443}
	if host, ok := destHost(m); !ok || host != "example.com" {
		t.Fatalf("destHost = %q, %v", host, ok)
	}
	if _, ok := destHost(&M.Metadata{DstIP: netip.MustParseAddr("172.19.0.22"), DstPort: 443}); ok {
		t.Fatal("локальный адрес должен быть отклонён")
	}
	if host, ok := destHost(&M.Metadata{DstIP: netip.MustParseAddr("149.154.167.50"), DstPort: 5222}); !ok || host != "149.154.167.50" {
		t.Fatalf("обычный адрес: %q %v", host, ok)
	}
}

// Соединение не должно блокироваться на этапе Dial: tun2socks ждёт 5 с,
// а Tor со Snowflake дольше. Диал происходит на первой записи.
func TestLazyConnDialsOnFirstWrite(t *testing.T) {
	tor, names := fakeTor(t)
	p := &torProxy{socks: tor}
	q := dnsQueryExample()
	ans := fakeAnswer(q)
	ip := ipFromTail(ans)

	start := time.Now()
	c, err := p.DialContext(context.Background(), &M.Metadata{Network: M.TCP, DstIP: ip, DstPort: 443})
	if err != nil {
		t.Fatalf("DialContext: %v", err)
	}
	if time.Since(start) > 100*time.Millisecond {
		t.Fatalf("DialContext блокировался %v", time.Since(start))
	}
	if c.RemoteAddr() == nil {
		t.Fatal("нет RemoteAddr")
	}
	if _, err := c.Write([]byte("ping")); err != nil {
		t.Fatalf("write: %v", err)
	}
	buf := make([]byte, 4)
	if _, err := io.ReadFull(c, buf); err != nil {
		t.Fatalf("read: %v", err)
	}
	if string(buf) != "ping" {
		t.Fatalf("эхо = %q", buf)
	}
	c.Close()

	select {
	case name := <-names:
		if name != "example.com" {
			t.Fatalf("Tor получил %q, ожидалось имя", name)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("CONNECT до Tor не дошёл")
	}
}

func TestResolveDNSViaTor(t *testing.T) {
	tor, _ := fakeTor(t)
	q := dnsQueryExample()
	ans, real := resolveDNS(tor, q)
	if !real {
		t.Fatal("ответ должен быть настоящим (через Tor)")
	}
	if ans[0] != q[0] || ans[1] != q[1] || answerRCode(ans) != 0 {
		t.Fatalf("ответ = % x", ans)
	}
	// Второй раз — из кэша, без нового соединения.
	if ans2, real2 := resolveDNS(tor, q); !real2 || string(ans2) != string(ans) {
		t.Fatal("кэш не сработал")
	}
	// Без Tor — фейковый адрес (другое имя, чтобы мимо кэша).
	other := dnsQueryExample()
	other[13] = 'z'
	other[0], other[1] = 0x66, 0x66
	if _, real3 := resolveDNS("127.0.0.1:1", other); real3 {
		t.Fatal("без Tor ответ должен быть фейковым")
	}
}

func TestDNSConnRepliesLocally(t *testing.T) {
	p := &torProxy{socks: "127.0.0.1:1"}
	pc, err := p.DialUDP(&M.Metadata{Network: M.UDP, DstIP: netip.MustParseAddr("10.0.0.1"), DstPort: 53})
	if err != nil {
		t.Fatal(err)
	}
	defer pc.Close()
	q := dnsQueryExample()
	if _, err := pc.WriteTo(q, &net.UDPAddr{IP: net.ParseIP("10.0.0.1"), Port: 53}); err != nil {
		t.Fatal(err)
	}
	_ = pc.SetReadDeadline(time.Now().Add(2 * time.Second))
	buf := make([]byte, 1500)
	n, from, err := pc.ReadFrom(buf)
	if err != nil {
		t.Fatalf("ReadFrom: %v", err)
	}
	if from.String() != "10.0.0.1:53" {
		t.Fatalf("источник = %v", from)
	}
	if buf[0] != q[0] || buf[1] != q[1] || buf[2]&0x80 == 0 {
		t.Fatalf("ответ не на наш запрос: % x", buf[:n])
	}
	if _, err := p.DialUDP(&M.Metadata{Network: M.UDP, DstIP: netip.MustParseAddr("1.1.1.1"), DstPort: 443}); err == nil {
		t.Fatal("UDP не к DNS должен отклоняться")
	}
}

func TestResolveDDRNodata(t *testing.T) {
	q := make([]byte, 12)
	binary.BigEndian.PutUint16(q[0:2], 0x7777)
	q[2] = 0x01
	binary.BigEndian.PutUint16(q[4:6], 1)
	q = append(q, 4, '_', 'd', 'n', 's', 8, 'r', 'e', 's', 'o', 'l', 'v', 'e', 'r', 4, 'a', 'r', 'p', 'a', 0)
	q = append(q, 0, 64, 0, 1)
	ans, real := resolveDNS("127.0.0.1:1", q)
	if !real {
		t.Fatal("DDR должен отвечать без Tor")
	}
	if answerRCode(ans) != 0 || binary.BigEndian.Uint16(ans[6:8]) != 0 {
		t.Fatalf("DDR: rcode=%d an=%d", answerRCode(ans), binary.BigEndian.Uint16(ans[6:8]))
	}
}
