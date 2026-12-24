package baseengine

import (
	"net/netip"
	"testing"
	"time"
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
