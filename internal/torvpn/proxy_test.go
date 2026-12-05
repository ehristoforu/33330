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

func TestTruncatedDNS(t *testing.T) {
	q := dnsQueryExample()
	got, err := truncatedDNS(q)
	if err != nil {
		t.Fatalf("truncatedDNS: %v", err)
	}
	if got[0] != 0x12 || got[1] != 0x34 {
		t.Fatalf("ID изменён: %x", got[:2])
	}
	if got[2]&0x80 == 0 {
		t.Fatal("QR не выставлен: это должен быть ответ")
	}
	if got[2]&0x02 == 0 {
		t.Fatal("TC не выставлен: клиент не перейдёт на TCP")
	}
	if rc := got[3] & 0x0F; rc != 0 {
		t.Fatalf("RCODE=%d, ожидался 0", rc)
	}
	if got[3]&0x01 != q[3]&0x01 {
		t.Fatal("RD-бит запроса потерян")
	}
	qd := binary.BigEndian.Uint16(got[4:6])
	an := binary.BigEndian.Uint16(got[6:8])
	if an != qd || qd != 1 {
		t.Fatalf("ANCOUNT=%d QDCOUNT=%d, ожидалось 1/1", an, qd)
	}
	if string(got[12:]) != string(q[12:]) {
		t.Fatal("секция вопроса изменилась")
	}
	if string(got) == string(q) {
		t.Fatal("ответ не должен совпадать с запросом")
	}
}

func TestTruncatedDNSShort(t *testing.T) {
	if _, err := truncatedDNS([]byte{1, 2, 3}); err == nil {
		t.Fatal("короткий пакет должен давать ошибку")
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
