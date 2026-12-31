package l3socks

import (
	"net/netip"
	"testing"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

func testResolver(hasV4, hasV6 bool) *resolver {
	return &resolver{hasV4: hasV4, hasV6: hasV6, timeout: time.Second, cache: make(map[string]cacheEntry)}
}

func TestPackQueryRoundTrip(t *testing.T) {
	raw, err := packQuery(42, "example.com", dnsmessage.TypeA)
	if err != nil {
		t.Fatalf("packQuery: %v", err)
	}
	var p dnsmessage.Parser
	header, err := p.Start(raw)
	if err != nil {
		t.Fatalf("parser start: %v", err)
	}
	if header.ID != 42 || !header.RecursionDesired {
		t.Fatalf("unexpected header: %+v", header)
	}
	question, err := p.Question()
	if err != nil {
		t.Fatalf("question: %v", err)
	}
	if question.Name.String() != "example.com." || question.Type != dnsmessage.TypeA || question.Class != dnsmessage.ClassINET {
		t.Fatalf("unexpected question: %+v", question)
	}
}

func TestParseReplyExtractsIPv4(t *testing.T) {
	name, err := dnsmessage.NewName("example.com.")
	if err != nil {
		t.Fatalf("name: %v", err)
	}
	reply := dnsmessage.Message{
		Header: dnsmessage.Header{ID: 7, Response: true, RecursionAvailable: true},
		Questions: []dnsmessage.Question{{
			Name:  name,
			Type:  dnsmessage.TypeA,
			Class: dnsmessage.ClassINET,
		}},
		Answers: []dnsmessage.Resource{{
			Header: dnsmessage.ResourceHeader{Name: name, Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET, TTL: 120},
			Body:   &dnsmessage.AResource{A: [4]byte{1, 2, 3, 4}},
		}},
	}
	raw, err := reply.Pack()
	if err != nil {
		t.Fatalf("pack reply: %v", err)
	}
	addrs, ttl, truncated, err := testResolver(true, false).parseReply(raw, 7)
	if err != nil {
		t.Fatalf("parseReply: %v", err)
	}
	if truncated {
		t.Fatal("unexpected truncated flag")
	}
	if len(addrs) != 1 || addrs[0] != netip.MustParseAddr("1.2.3.4") {
		t.Fatalf("unexpected addrs: %v", addrs)
	}
	if ttl != 120 {
		t.Fatalf("unexpected ttl: %d", ttl)
	}
}

func TestParseReplyDropsDisabledFamily(t *testing.T) {
	name, err := dnsmessage.NewName("example.org.")
	if err != nil {
		t.Fatalf("name: %v", err)
	}
	reply := dnsmessage.Message{
		Header: dnsmessage.Header{ID: 9, Response: true},
		Questions: []dnsmessage.Question{{
			Name:  name,
			Type:  dnsmessage.TypeAAAA,
			Class: dnsmessage.ClassINET,
		}},
		Answers: []dnsmessage.Resource{{
			Header: dnsmessage.ResourceHeader{Name: name, Type: dnsmessage.TypeAAAA, Class: dnsmessage.ClassINET, TTL: 60},
			Body:   &dnsmessage.AAAAResource{AAAA: [16]byte{0x26, 0x06, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}},
		}},
	}
	raw, err := reply.Pack()
	if err != nil {
		t.Fatalf("pack reply: %v", err)
	}
	addrs, _, _, err := testResolver(true, false).parseReply(raw, 9)
	if err != nil {
		t.Fatalf("parseReply: %v", err)
	}
	if len(addrs) != 0 {
		t.Fatalf("expected no addresses with IPv6 disabled, got %v", addrs)
	}
	addrs, _, _, err = testResolver(true, true).parseReply(raw, 9)
	if err != nil {
		t.Fatalf("parseReply v6: %v", err)
	}
	if len(addrs) != 1 || addrs[0].String() != "2606:4700::1" {
		t.Fatalf("unexpected v6 addrs: %v", addrs)
	}
}

func TestParseReplyRejectsBadID(t *testing.T) {
	name, err := dnsmessage.NewName("example.net.")
	if err != nil {
		t.Fatalf("name: %v", err)
	}
	reply := dnsmessage.Message{
		Header: dnsmessage.Header{ID: 11, Response: true},
		Questions: []dnsmessage.Question{{
			Name:  name,
			Type:  dnsmessage.TypeA,
			Class: dnsmessage.ClassINET,
		}},
	}
	raw, err := reply.Pack()
	if err != nil {
		t.Fatalf("pack reply: %v", err)
	}
	if _, _, _, err := testResolver(true, false).parseReply(raw, 12); err == nil {
		t.Fatal("expected id mismatch error")
	}
}

func TestParseDNSServers(t *testing.T) {
	servers, err := parseDNSServers([]string{"1.1.1.1", " 2606:4700:4700::1111 ", ""})
	if err != nil {
		t.Fatalf("parseDNSServers: %v", err)
	}
	if len(servers) != 2 || servers[0] != netip.MustParseAddr("1.1.1.1") || servers[1] != netip.MustParseAddr("2606:4700:4700::1111") {
		t.Fatalf("unexpected servers: %v", servers)
	}
	if _, err := parseDNSServers([]string{"not-an-ip"}); err == nil {
		t.Fatal("expected error for invalid server")
	}
	if _, err := parseDNSServers(nil); err == nil {
		t.Fatal("expected error for empty server list")
	}
}
