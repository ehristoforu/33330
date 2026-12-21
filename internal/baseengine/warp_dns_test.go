package baseengine

import (
	"encoding/binary"
	"net/netip"
	"testing"
	"time"
)

func buildDNSResponse(qname string, addr [4]byte) []byte {
	q := buildDNSQuery(qname)
	resp := make([]byte, len(q))
	copy(resp, q)
	resp[2] = 0x81
	resp[3] = 0x80
	binary.BigEndian.PutUint16(resp[6:8], 1)
	resp = append(resp,
		0xC0, 0x0C,
		0x00, 0x01,
		0x00, 0x01,
		0x00, 0x00, 0x01, 0x2C,
		0x00, 0x04,
	)
	resp = append(resp, addr[:]...)
	return resp
}

func buildDNSQuery(qname string) []byte {
	q := make([]byte, 12)
	binary.BigEndian.PutUint16(q[4:6], 1)
	off := 12
	label := make([]byte, 0, 16)
	flush := func() {
		if len(label) == 0 {
			return
		}
		q = append(q, byte(len(label)))
		q = append(q, label...)
		label = label[:0]
	}
	for i := 0; i < len(qname); i++ {
		if qname[i] == '.' {
			flush()
			continue
		}
		label = append(label, qname[i])
	}
	flush()
	q = append(q, 0x00, 0x00, 0x01, 0x00, 0x01)
	_ = off
	return q
}

func TestWarpDNSClassificationAndMapping(t *testing.T) {
	r := &warpRouter{
		warpIPs:      make(map[netip.Addr]time.Time),
		bypassIPs:    make(map[netip.Addr]time.Time),
		defaultSplit: append([]string(nil), defaultWarpSplitSuffixes...),
		customSplit:  []string{"example.com"},
		bypass:       []string{"vk.com"},
	}
	if got := r.routeHost("discord.com"); got != routeWarp {
		t.Fatalf("discord route = %v", got)
	}
	if got := r.routeHost("cdn.discord.com"); got != routeWarp {
		t.Fatalf("sub discord route = %v", got)
	}
	if got := r.routeHost("vk.com"); got != routeBypass {
		t.Fatalf("vk route = %v", got)
	}
	if got := r.routeHost("mail.ru"); got != routeNone {
		t.Fatalf("ru direct route = %v", got)
	}
	if got := r.routeHost("sub.example.com"); got != routeWarp {
		t.Fatalf("custom split route = %v", got)
	}
	q := buildDNSQuery("gateway.discord.gg")
	resp := buildDNSResponse("gateway.discord.gg", [4]byte{203, 0, 113, 7})
	if got := dnsQuestionName(q); got != "gateway.discord.gg" {
		t.Fatalf("qname = %q", got)
	}
	addrs := dnsAnswerAddrs(resp)
	if len(addrs) != 1 || addrs[0].addr != netip.MustParseAddr("203.0.113.7") {
		t.Fatalf("answers = %+v", addrs)
	}
	r.noteDNSResponse(q, resp)
	if got := r.routeIP(netip.MustParseAddr("203.0.113.7"), 443); got != routeWarp {
		t.Fatalf("mapped warp ip route = %v", got)
	}
	if got := r.routeIP(netip.MustParseAddr("198.51.100.1"), 853); got != routeWarp {
		t.Fatalf("dot route = %v", got)
	}
	vkQuery := buildDNSQuery("vk.com")
	vkResp := buildDNSResponse("vk.com", [4]byte{198, 51, 100, 9})
	r.noteDNSResponse(vkQuery, vkResp)
	if got := r.routeIP(netip.MustParseAddr("198.51.100.9"), 443); got != routeBypass {
		t.Fatalf("mapped bypass ip route = %v", got)
	}
}
