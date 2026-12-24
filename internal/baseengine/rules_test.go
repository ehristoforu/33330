package baseengine

import "testing"

func TestDomainRules(t *testing.T) {
	cfg, err := ParseConfig([]string{
		"--domain-rule", "example.com=direct",
		"--rule=*.blocked.org:block",
		"--domain-rule=video.example:warp",
		"--domain-rule=bad=unknown",
	})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(cfg.DomainRules) != 3 {
		t.Fatalf("rules = %+v", cfg.DomainRules)
	}
	e := &Engine{cfg: cfg}
	if act, ok := e.domainRuleAction("sub.example.com"); !ok || act != "direct" {
		t.Fatalf("direct rule = %q %v", act, ok)
	}
	if act, ok := e.domainRuleAction("blocked.org"); !ok || act != "block" {
		t.Fatalf("block rule = %q %v", act, ok)
	}
	if act, ok := e.domainRuleAction("other.org"); ok || act != "" {
		t.Fatalf("unexpected rule = %q %v", act, ok)
	}
	if _, ok := ParseDomainRule("noaction"); ok {
		t.Fatal("invalid rule accepted")
	}
}
