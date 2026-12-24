package baseengine

import (
	"net/netip"
	"testing"
)

func TestDirectDomainRouterBypassesRussianSuffix(t *testing.T) {
	cfg := defaultConfig()
	cfg.DirectRUDomains = true
	cfg.DirectDomains = []string{"example.org"}
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	r := newDirectRouter(e, cfg)
	if r == nil {
		t.Fatal("direct router not created")
	}
	if got := r.routeHost("site.ru"); got != routeBypass {
		t.Fatalf("site.ru route = %v", got)
	}
	if got := r.routeHost("sub.example.org"); got != routeBypass {
		t.Fatalf("example.org route = %v", got)
	}
	if got := r.routeHost("example.com"); got != routeNone {
		t.Fatalf("example.com route = %v", got)
	}
	if got := r.routeIP(netip.MustParseAddr("198.51.100.1"), 853); got != routeNone {
		t.Fatalf("DoT without dialer route = %v", got)
	}
	q := buildDNSQuery("site.ru")
	resp := buildDNSResponse("site.ru", [4]byte{198, 51, 100, 7})
	r.noteDNSResponse(q, resp)
	if got := r.routeIP(netip.MustParseAddr("198.51.100.7"), 443); got != routeBypass {
		t.Fatalf("resolved bypass ip route = %v", got)
	}
}

func TestDirectDomainConfigParsing(t *testing.T) {
	cfg, err := ParseConfig([]string{"--direct-domains", ".ru,example.org", "--direct-ru-domains"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if !cfg.DirectRUDomains {
		t.Fatal("direct ru flag not set")
	}
	if len(cfg.DirectDomains) != 2 || cfg.DirectDomains[0] != ".ru" {
		t.Fatalf("direct domains = %+v", cfg.DirectDomains)
	}
	rules := directBypassRules(cfg)
	seen := make(map[string]bool)
	for _, rule := range rules {
		if seen[rule] {
			t.Fatalf("duplicate rule %q in %+v", rule, rules)
		}
		seen[rule] = true
	}
	if !seen["ru"] || !seen["vk.com"] || !seen["example.org"] {
		t.Fatalf("rules = %+v", rules)
	}
}

func TestDirectRouterWarpRouterStillWorks(t *testing.T) {
	r := &warpRouter{
		defaultSplit: append([]string(nil), defaultWarpSplitSuffixes...),
		bypass:       []string{"ru"},
		youtube:      true,
	}
	if got := r.routeHost("site.ru"); got != routeBypass {
		t.Fatalf("site.ru bypass = %v", got)
	}
	if got := r.routeHost("discord.com"); got != routeNone {
		t.Fatalf("discord without dialer = %v", got)
	}
}
