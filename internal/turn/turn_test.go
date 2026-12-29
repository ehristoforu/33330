package turn

import (
	"bytes"
	"context"
	"encoding/binary"
	"net"
	"strings"
	"testing"
)

func TestSTUNMarshalParseRoundTrip(t *testing.T) {
	m := newSTUN(typeBindingRequest)
	m.TxID = [12]byte{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12}
	m.add(attrSoftware, []byte("framecraft"))
	m.addU32(attrLifetime, 600)
	m.addXorAddr(attrXorMapped, net.IPv4(1, 2, 3, 4).To4(), 1234)

	raw := m.marshal(nil)
	parsed, err := parseSTUN(raw)
	if err != nil {
		t.Fatal(err)
	}
	if parsed.Type != typeBindingRequest || parsed.Method != (typeBindingRequest&0x0FEF) || parsed.Class != 0 {
		t.Fatalf("parsed header = %+v", parsed)
	}
	if parsed.TxID != m.TxID {
		t.Fatalf("txid = %v", parsed.TxID)
	}
	if v, ok := parsed.get(attrSoftware); !ok || string(v) != "framecraft" {
		t.Fatalf("software = %q, %v", v, ok)
	}
	if v, ok := parsed.get(attrLifetime); !ok || binary.BigEndian.Uint32(v) != 600 {
		t.Fatalf("lifetime = %x, %v", v, ok)
	}
	if _, ok := parsed.get(attrFingerprint); !ok {
		t.Fatal("missing fingerprint attribute")
	}
	v, ok := parsed.get(attrXorMapped)
	if !ok || len(v) != 8 || v[1] != 1 {
		t.Fatalf("xor mapped = %x, %v", v, ok)
	}
	port := binary.BigEndian.Uint16(v[2:4]) ^ uint16(magicCookie>>16)
	if port != 1234 {
		t.Fatalf("decoded xor port = %d", port)
	}
	cookie := []byte{0x21, 0x12, 0xA4, 0x42}
	for i := 0; i < 4; i++ {
		if v[4+i]^cookie[i] != byte(i+1) {
			t.Fatalf("decoded xor ip = %x", v[4:])
		}
	}
	if _, ok := parsed.get(attrIntegrity); ok {
		t.Fatal("unauthenticated message has integrity attribute")
	}
	if parsed.verify(nil) {
		t.Fatal("unauthenticated message verified")
	}
}

func TestSTUNAuthenticatedVerify(t *testing.T) {
	key := longTermKey("user", "realm", "pass")
	m := newSTUN(typeAllocateRequest)
	m.TxID = [12]byte{9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9}
	m.add(attrUsername, []byte("user"))
	raw := m.marshal(key)

	parsed, err := parseSTUN(raw)
	if err != nil {
		t.Fatal(err)
	}
	if !parsed.verify(key) {
		t.Fatal("valid integrity not verified")
	}
	if parsed.verify(longTermKey("user", "realm", "other")) {
		t.Fatal("wrong key verified")
	}

	tampered, err := parseSTUN(raw)
	if err != nil {
		t.Fatal(err)
	}
	for i := range tampered.Attrs {
		if tampered.Attrs[i].Type == attrUsername {
			tampered.Attrs[i].Value[0] ^= 0xff
		}
	}
	if tampered.verify(key) {
		t.Fatal("tampered message verified")
	}

	if len(key) != 16 || bytes.Equal(key, longTermKey("other", "realm", "pass")) {
		t.Fatal("longTermKey does not depend on credentials")
	}
}

func TestSTUNParseErrors(t *testing.T) {
	if _, err := parseSTUN(nil); err == nil {
		t.Fatal("nil STUN accepted")
	}
	if _, err := parseSTUN(make([]byte, 19)); err == nil {
		t.Fatal("short STUN accepted")
	}
	txid := [12]byte{1}
	badCookie := makeHeader(typeBindingRequest, 0, txid)
	badCookie[4] ^= 0xff
	if _, err := parseSTUN(badCookie); err == nil {
		t.Fatal("bad cookie accepted")
	}
	truncated := makeHeader(typeBindingRequest, 8, txid)
	if _, err := parseSTUN(truncated); err == nil {
		t.Fatal("truncated body accepted")
	}
	badAttr := append(makeHeader(typeBindingRequest, 4, txid), 0, 1, 0, 8)
	if _, err := parseSTUN(badAttr); err == nil {
		t.Fatal("attr exceeding message accepted")
	}
	padded := append(makeHeader(typeBindingRequest, 8, txid), 0, 1, 0, 1, 'x', 0, 0, 0)
	parsed, err := parseSTUN(padded)
	if err != nil {
		t.Fatal(err)
	}
	if v, ok := parsed.get(attrMapped); !ok || string(v) != "x" {
		t.Fatalf("padded attr = %q, %v", v, ok)
	}
}

func TestSTUNErrorCode(t *testing.T) {
	if code, msg := errorCode(&stunMsg{}); code != 0 || msg != "" {
		t.Fatalf("empty error = %d %q", code, msg)
	}
	m := &stunMsg{}
	m.add(attrErrorCode, []byte{0, 0, 4, 4, 'n', 'o', 't', '-', 'f', 'o', 'u', 'n', 'd'})
	if code, msg := errorCode(m); code != 404 || msg != "not-found" {
		t.Fatalf("errorCode = %d %q", code, msg)
	}
	short := &stunMsg{}
	short.add(attrErrorCode, []byte{0, 0, 1})
	if code, msg := errorCode(short); code != 0 || msg != "" {
		t.Fatalf("short errorCode = %d %q", code, msg)
	}
}

func TestSplitTargetAndParseURL(t *testing.T) {
	cases := []struct {
		raw       string
		transport string
		host      string
		tr        string
		tls       bool
		wantErr   bool
	}{
		{"turn:1.2.3.4:3478?transport=tcp", "", "1.2.3.4:3478", "tcp", false, false},
		{"turn:1.2.3.4", "udp", "1.2.3.4:3478", "udp", false, false},
		{"turns:example.com", "", "example.com:5349", "udp", true, false},
		{"turns:example.com:443?transport=tcp", "", "example.com:443", "tcp", true, false},
		{"1.2.3.4:3478", "", "1.2.3.4:3478", "udp", false, false},
		{"turn:2001:db8::1", "", "", "", false, true},
	}
	for _, tc := range cases {
		host, tr, tls, err := splitTarget(tc.raw, tc.transport)
		if tc.wantErr {
			if err == nil {
				t.Fatalf("splitTarget(%q) succeeded", tc.raw)
			}
			continue
		}
		if err != nil || host != tc.host || tr != tc.tr || tls != tc.tls {
			t.Fatalf("splitTarget(%q, %q) = %q, %q, %v, %v", tc.raw, tc.transport, host, tr, tls, err)
		}
	}

	uCases := []struct {
		raw       string
		scheme    string
		host      string
		port      int
		transport string
		wantErr   bool
	}{
		{"turn://1.2.3.4:3478?transport=tcp", "turn", "1.2.3.4", 3478, "tcp", false},
		{"turn://1.2.3.4?transport=udp", "turn", "1.2.3.4", 3478, "udp", false},
		{"turns://example.com", "turns", "example.com", 5349, "udp", false},
		{"://bad", "", "", 0, "", true},
	}
	for _, tc := range uCases {
		scheme, host, port, transport, err := ParseURL(tc.raw)
		if tc.wantErr {
			if err == nil {
				t.Fatalf("ParseURL(%q) succeeded", tc.raw)
			}
			continue
		}
		if err != nil || scheme != tc.scheme || host != tc.host || port != tc.port || transport != tc.transport {
			t.Fatalf("ParseURL(%q) = %q, %q, %d, %q, %v", tc.raw, scheme, host, port, transport, err)
		}
	}
}

func TestClientWithoutRelay(t *testing.T) {
	ctx := context.Background()
	var c Client
	if c.RelayAddr() != nil || c.MappedAddr() != nil {
		t.Fatal("zero client has addresses")
	}
	if err := c.Bind(ctx, &net.UDPAddr{}); err == nil {
		t.Fatal("bind without relay succeeded")
	}
	peer := &net.UDPAddr{IP: net.IPv4(1, 2, 3, 4), Port: 3478}
	if err := c.WriteTo(make([]byte, 65532), peer); err == nil {
		t.Fatal("oversized write succeeded")
	}
	if err := c.WriteTo([]byte("payload"), peer); err == nil {
		t.Fatal("write without relay succeeded")
	}
	if _, err := c.ReadPacket(ctx); err == nil {
		t.Fatal("read without relay succeeded")
	}
	if err := c.Close(); err != nil {
		t.Fatalf("close zero client: %v", err)
	}
	if _, err := Dial(ctx, Credentials{}, Options{}); err == nil || !strings.Contains(err.Error(), "no urls") {
		t.Fatalf("Dial without urls = %v", err)
	}
}
