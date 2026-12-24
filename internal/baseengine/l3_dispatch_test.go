package baseengine

import (
	"net/netip"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/awgmode"
)

func TestDomainRuleIPMemory(t *testing.T) {
	e := NewEngine(&Config{DomainRules: []DomainRule{{Pattern: "example.com", Action: "warp"}}})
	resp := buildDNSResponse("example.com", [4]byte{203, 0, 113, 9})
	e.rememberDomainRuleIPs("www.example.com", resp)
	ip := netip.MustParseAddr("203.0.113.9")
	action, ok := e.domainRuleForIP(ip)
	if !ok || action != "warp" {
		t.Fatalf("action = %q ok=%v", action, ok)
	}
	if _, ok := e.domainRuleForIP(netip.MustParseAddr("203.0.113.10")); ok {
		t.Fatal("unrelated IP must not have rule")
	}
	e.ruleMu.Lock()
	e.ruleIPs[ip] = domainRuleIP{action: "warp", expire: time.Now().Add(-time.Second)}
	e.ruleMu.Unlock()
	if _, ok := e.domainRuleForIP(ip); ok {
		t.Fatal("expired rule must be dropped")
	}
}

func TestDecideL3Actions(t *testing.T) {
	e := NewEngine(&Config{
		DomainRules: []DomainRule{
			{Pattern: "direct.example", Action: "direct"},
			{Pattern: "warp.example", Action: "warp"},
			{Pattern: "block.example", Action: "block"},
		},
	})
	if got := e.decideL3("direct.example", netip.Addr{}, 443, nil, false); got != L3Direct {
		t.Fatalf("direct = %v", got)
	}
	if got := e.decideL3("warp.example", netip.Addr{}, 443, nil, false); got != L3Warp {
		t.Fatalf("warp = %v", got)
	}
	if got := e.decideL3("block.example", netip.Addr{}, 443, nil, false); got != L3Block {
		t.Fatalf("block = %v", got)
	}
	if got := e.decideL3("plain.example", netip.Addr{}, 443, nil, false); got != L3DPI {
		t.Fatalf("plain = %v", got)
	}
	e.rememberDomainRuleIPs("warp.example", buildDNSResponse("warp.example", [4]byte{198, 51, 100, 7}))
	if got := e.decideL3("", netip.MustParseAddr("198.51.100.7"), 443, nil, true); got != L3Warp {
		t.Fatalf("ip warp = %v", got)
	}
	e.cfg.DirectDomains = []string{"direct.example"}
	e.setWarpRouter(newDirectRouter(e, e.cfg))
	if got := e.decideL3("sub.direct.example", netip.MustParseAddr("8.8.8.8"), 443, nil, false); got != L3Direct {
		t.Fatalf("direct router = %v", got)
	}
}

func TestDecideL3StaticWarpSplitUDP(t *testing.T) {
	e := NewEngine(&Config{WarpSplitDomains: []string{"discord.com"}, WarpYoutube: true})
	r := &warpRouter{
		e:            e,
		dialer:       &awgmode.WarpDialer{},
		warpIPs:      make(map[netip.Addr]time.Time),
		bypassIPs:    make(map[netip.Addr]time.Time),
		defaultSplit: append([]string(nil), defaultWarpSplitSuffixes...),
		bypass:       []string{"bypass.example"},
		youtube:      true,
	}
	e.setWarpRouter(r)
	stun := []byte{
		0x00, 0x01, 0x00, 0x08, 0x21, 0x12, 0xA4, 0x42,
		0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
		0x80, 0x22, 0x00, 0x04, 'F', 'C', 'R', 'A',
	}
	discord := make([]byte, 74)
	discord[0], discord[1], discord[2], discord[3] = 0, 1, 0, 0x46
	cases := []struct {
		host    string
		ip      string
		port    int
		payload []byte
		udp     bool
		want    L3Action
	}{
		{"", "149.154.167.50", 443, nil, true, L3Warp},
		{"", "8.8.8.8", 3478, nil, true, L3Warp},
		{"", "8.8.8.8", 443, stun, true, L3Warp},
		{"", "66.22.195.1", 40000, discord, true, L3Warp},
		{"", "8.8.8.8", 53, stun, true, L3DPI},
		{"bypass.example", "8.8.8.8", 443, nil, true, L3Direct},
		{"discord.com", "8.8.8.8", 443, nil, false, L3Warp},
		{"rr1---sn-abc.googlevideo.com", "8.8.8.8", 443, nil, false, L3Warp},
	}
	for _, tc := range cases {
		ip := netip.MustParseAddr(tc.ip)
		if got := e.decideL3(tc.host, ip, tc.port, tc.payload, tc.udp); got != tc.want {
			t.Fatalf("decideL3(%s %s:%d udp=%v) = %v, want %v", tc.host, tc.ip, tc.port, tc.udp, got, tc.want)
		}
	}
}
