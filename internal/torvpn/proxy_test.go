package torvpn

import (
	"encoding/binary"
	"net"
	"testing"
)

// Собирает DNS-запрос A example.com с RD=1.
func dnsQueryExample() []byte {
	q := make([]byte, 0, 29)
	q = append(q, 0x12, 0x34) // ID
	q = append(q, 0x01, 0x00) // RD
	q = append(q, 0x00, 0x01) // QDCOUNT
	q = append(q, 0x00, 0x00) // ANCOUNT
	q = append(q, 0x00, 0x00) // NSCOUNT
	q = append(q, 0x00, 0x00) // ARCOUNT
	q = append(q, 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e')
	q = append(q, 3, 'c', 'o', 'm', 0)
	q = append(q, 0x00, 0x01) // QTYPE A
	q = append(q, 0x00, 0x01) // QCLASS IN
	return q
}

func TestFakeAnswerA(t *testing.T) {
	q := dnsQueryExample()
	got := fakeAnswer(q)
	if got[0] != 0x12 || got[1] != 0x34 {
		t.Fatalf("ID изменён: %x", got[:2])
	}
	if got[2]&0x80 == 0 {
		t.Fatal("QR не выставлен")
	}
	if rc := answerRCode(got); rc != 0 {
		t.Fatalf("RCODE=%d", rc)
	}
	if binary.BigEndian.Uint16(got[4:6]) != 1 || binary.BigEndian.Uint16(got[6:8]) != 1 {
		t.Fatalf("QDCOUNT/ANCOUNT = %d/%d", binary.BigEndian.Uint16(got[4:6]), binary.BigEndian.Uint16(got[6:8]))
	}
	ip := net.IP(got[len(got)-4:])
	if ip[0] != 0xc6 || (ip[1] != 18 && ip[1] != 19) {
		t.Fatalf("адрес вне 198.18.0.0/15: %v", ip)
	}
	// То же имя — тот же адрес, и адрес ведёт обратно к имени.
	if again := net.IP(fakeAnswer(q)[len(got)-4:]); !again.Equal(ip) {
		t.Fatalf("адрес нестабилен: %v / %v", ip, again)
	}
	name, ok := dnsMap.name(ip)
	if !ok || name != "example.com" {
		t.Fatalf("name(%v) = %q, %v", ip, name, ok)
	}
}

func TestFakeAnswerAAAA(t *testing.T) {
	q := dnsQueryExample()
	q[len(q)-4] = 0 // QTYPE = AAAA? нет — правим старший байт типа
	q[len(q)-3] = 28
	got := fakeAnswer(q)
	if rc := answerRCode(got); rc != 0 {
		t.Fatalf("RCODE=%d", rc)
	}
	if binary.BigEndian.Uint16(got[6:8]) != 0 {
		t.Fatal("AAAA не должен получать адрес")
	}
}

func TestFakeDestRewrite(t *testing.T) {
	q := dnsQueryExample()
	ans := fakeAnswer(q)
	ip := net.IP(ans[len(ans)-4:])

	req := []byte{5, 1, 0, 1}
	req = append(req, ip...)
	req = append(req, 0x01, 0xBB) // 443

	name, inFake, known := fakeDest(req)
	if !inFake || !known || name != "example.com" {
		t.Fatalf("fakeDest = %q, %v, %v", name, inFake, known)
	}
	rw := rewriteToName(req, name)
	if rw[3] != 3 || rw[4] != byte(len(name)) || string(rw[5:5+len(name)]) != name {
		t.Fatalf("rewrite = % x", rw)
	}
	if binary.BigEndian.Uint16(rw[len(rw)-2:]) != 443 {
		t.Fatal("порт потерян")
	}
	// Обычный адрес не должен считаться фейковым.
	if _, inFake, _ := fakeDest([]byte{5, 1, 0, 1, 1, 1, 1, 1, 0, 80}); inFake {
		t.Fatal("1.1.1.1 принят за фейковый адрес")
	}
	// Адрес из пула без имени — отказ.
	if _, inFake, known := fakeDest([]byte{5, 1, 0, 1, 198, 19, 255, 254, 0, 80}); !inFake || known {
		t.Fatal("неизвестный адрес пула должен быть inFake и !known")
	}
}

func TestParseUDPHeader(t *testing.T) {
	// RSV(2) FRAG(1) ATYP(1) ADDR PORT DATA
	ipv4 := []byte{0, 0, 0, 1, 127, 0, 0, 1, 0, 53, 0xAA, 0xBB}
	payload, atyp, tail, ok := parseUDPHeader(ipv4)
	if !ok || atyp != 1 {
		t.Fatalf("ipv4: ok=%v atyp=%d", ok, atyp)
	}
	if len(payload) != 2 || payload[0] != 0xAA || payload[1] != 0xBB {
		t.Fatalf("ipv4 payload: %x", payload)
	}
	if len(tail) != 6 || binary.BigEndian.Uint16(tail[4:]) != 53 {
		t.Fatalf("ipv4 addr/port: %x", tail)
	}

	ipv6 := []byte{0, 0, 0, 4}
	ipv6 = append(ipv6, net.ParseIP("2001:db8::1").To16()...)
	ipv6 = append(ipv6, 0, 53, 1)
	_, atyp, tail, ok = parseUDPHeader(ipv6)
	if !ok || atyp != 4 || len(tail) != 18 || binary.BigEndian.Uint16(tail[16:]) != 53 {
		t.Fatalf("ipv6: ok=%v atyp=%d tail=%x", ok, atyp, tail)
	}

	domain := []byte{0, 0, 0, 3, 3, 'a', 'b', 'c', 0, 53, 9}
	_, atyp, tail, ok = parseUDPHeader(domain)
	if !ok || atyp != 3 || binary.BigEndian.Uint16(tail[len(tail)-2:]) != 53 {
		t.Fatalf("domain: ok=%v atyp=%d tail=%x", ok, atyp, tail)
	}

	if _, _, _, ok := parseUDPHeader([]byte{0, 0, 1, 1, 1, 2}); ok {
		t.Fatal("фрагментированный пакет должен отбрасываться")
	}
	if _, _, _, ok := parseUDPHeader([]byte{0, 0, 0, 1, 1}); ok {
		t.Fatal("обрезанный пакет должен отбрасываться")
	}
}

func TestSocksDest(t *testing.T) {
	cases := []struct {
		name string
		req  []byte
		want string
	}{
		{"ipv4", []byte{5, 1, 0, 1, 1, 2, 3, 4, 0x01, 0xBB}, "1.2.3.4:443"},
		{"domain", []byte{5, 1, 0, 3, 3, 'a', 'b', 'c', 0, 53}, "abc:53"},
		{"short", []byte{5, 1}, "?"},
	}
	for _, c := range cases {
		if got := socksDest(c.req); got != c.want {
			t.Errorf("%s: got %q, want %q", c.name, got, c.want)
		}
	}
}

func TestIsBogonDest(t *testing.T) {
	req := func(a, b, c, d byte) []byte {
		return []byte{5, 1, 0, 1, a, b, c, d, 1, 187}
	}
	for _, ip := range [][4]byte{
		{10, 0, 0, 1}, {127, 0, 0, 1}, {172, 19, 0, 22}, {192, 168, 1, 1},
		{169, 254, 1, 1}, {100, 100, 0, 1}, {0, 0, 0, 0},
	} {
		if !isBogonDest(req(ip[0], ip[1], ip[2], ip[3])) {
			t.Errorf("%v должен считаться локальным", ip)
		}
	}
	for _, ip := range [][4]byte{{1, 1, 1, 1}, {149, 154, 167, 50}, {8, 8, 8, 8}} {
		if isBogonDest(req(ip[0], ip[1], ip[2], ip[3])) {
			t.Errorf("%v не должен считаться локальным", ip)
		}
	}
}
