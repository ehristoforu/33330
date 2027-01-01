package baseengine

import (
	"net/netip"
	"strings"
	"time"
)

func normalizeDomainRule(raw string) string {
	s := strings.ToLower(strings.TrimSpace(raw))
	s = strings.TrimPrefix(s, "*.")
	s = strings.TrimPrefix(s, ".")
	s = strings.TrimSuffix(s, ".")
	return s
}

func matchDomainSuffix(host string, suffixes []string) bool {
	if host == "" {
		return false
	}
	for _, sfx := range suffixes {
		if host == sfx || strings.HasSuffix(host, "."+sfx) {
			return true
		}
	}
	return false
}

func isRUDomesticDomain(host string) bool {
	if host == "ru" || strings.HasSuffix(host, ".ru") || strings.HasSuffix(host, ".su") ||
		strings.HasSuffix(host, ".xn--p1ai") {
		return true
	}
	return matchDomainSuffix(host, ruDomesticSuffixes)
}

func (r *warpRouter) routeHost(host string) routeDecision {
	r.mu.Lock()
	defer r.mu.Unlock()
	h := normalizeHost(host)
	if h == "" {
		return routeNone
	}
	if matchDomainSuffix(h, r.bypass) {
		return routeBypass
	}
	if r.directOnly {
		return routeNone
	}
	if matchDomainSuffix(h, r.customSplit) {
		return routeWarp
	}
	if r.youtube && !isRUDomesticDomain(h) && isYouTubeEcosystem(h) {
		return routeWarp
	}
	if !isRUDomesticDomain(h) && isYouTubeEcosystem(h) && r.e != nil && r.e.deadCDNHost(h) {
		return routeWarp
	}
	if !isRUDomesticDomain(h) && matchDomainSuffix(h, r.defaultSplit) {
		return routeWarp
	}
	return routeNone
}

func (r *warpRouter) routeIP(ip netip.Addr, port int) routeDecision {
	if !ip.IsValid() {
		return routeNone
	}
	ip = ip.Unmap()
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsMulticast() || ip.IsUnspecified() {
		return routeNone
	}
	now := time.Now()
	r.mu.Lock()
	defer r.mu.Unlock()
	if exp, ok := r.bypassIPs[ip]; ok && now.Before(exp) {
		return routeBypass
	}
	if r.directOnly {
		return routeNone
	}
	if exp, ok := r.warpIPs[ip]; ok && now.Before(exp) {
		return routeWarp
	}
	if port == 853 {
		return routeWarp
	}
	return routeNone
}

func (r *warpRouter) routeFor(target targetAddr, host string) routeDecision {
	if d := r.routeHost(host); d != routeNone {
		return d
	}
	return r.routeIP(target.effectiveIP(), target.Port)
}

func (r *warpRouter) rememberWarpIP(ip netip.Addr) {
	if !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	r.mu.Lock()
	if len(r.warpIPs) > 8192 {
		r.warpIPs = make(map[netip.Addr]time.Time)
	}
	r.warpIPs[ip] = time.Now().Add(10 * time.Minute)
	r.mu.Unlock()
}
