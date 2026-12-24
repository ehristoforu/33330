package baseengine

import (
	"net/netip"
	"strings"
	"time"
)

type DomainRule struct {
	Pattern string
	Action  string
}

func ParseDomainRule(raw string) (DomainRule, bool) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return DomainRule{}, false
	}
	cut := -1
	if idx := strings.LastIndexAny(s, "=:"); idx > 0 {
		cut = idx
	}
	if cut <= 0 || cut+1 >= len(s) {
		return DomainRule{}, false
	}
	pattern := normalizeHostASCII(strings.TrimPrefix(strings.TrimPrefix(s[:cut], "*."), "."))
	action := strings.ToLower(strings.TrimSpace(s[cut+1:]))
	switch action {
	case "direct", "warp", "block", "dpi":
	default:
		return DomainRule{}, false
	}
	if pattern == "" {
		return DomainRule{}, false
	}
	return DomainRule{Pattern: pattern, Action: action}, true
}

func (e *Engine) domainRuleAction(host string) (string, bool) {
	h := normalizeHostASCII(host)
	if h == "" || len(e.cfg.DomainRules) == 0 {
		return "", false
	}
	for _, rule := range e.cfg.DomainRules {
		if h == rule.Pattern || strings.HasSuffix(h, "."+rule.Pattern) {
			return rule.Action, true
		}
	}
	return "", false
}

const domainRuleIPTTL = 10 * time.Minute

type domainRuleIP struct {
	action string
	expire time.Time
}

func (e *Engine) rememberDomainRuleIPs(name string, resp []byte) {
	if e == nil {
		return
	}
	action, ok := e.domainRuleAction(name)
	if !ok || action == "dpi" {
		return
	}
	ips := extractIPv4Answers(resp)
	if len(ips) == 0 {
		return
	}
	now := time.Now()
	e.ruleMu.Lock()
	if e.ruleIPs == nil {
		e.ruleIPs = make(map[netip.Addr]domainRuleIP)
	}
	if len(e.ruleIPs) > 512 {
		for ip, entry := range e.ruleIPs {
			if !now.Before(entry.expire) {
				delete(e.ruleIPs, ip)
			}
		}
		if len(e.ruleIPs) > 1024 {
			e.ruleIPs = make(map[netip.Addr]domainRuleIP)
		}
	}
	for _, b := range ips {
		e.ruleIPs[netip.AddrFrom4(b)] = domainRuleIP{action: action, expire: now.Add(domainRuleIPTTL)}
	}
	e.ruleMu.Unlock()
}

func (e *Engine) domainRuleForIP(ip netip.Addr) (string, bool) {
	if e == nil || !ip.IsValid() {
		return "", false
	}
	ip = ip.Unmap()
	now := time.Now()
	e.ruleMu.Lock()
	entry, ok := e.ruleIPs[ip]
	if ok && !now.Before(entry.expire) {
		delete(e.ruleIPs, ip)
		ok = false
	}
	e.ruleMu.Unlock()
	if !ok {
		return "", false
	}
	return entry.action, true
}
