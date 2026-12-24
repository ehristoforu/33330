package baseengine

import "strings"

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
