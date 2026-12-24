package baseengine

import (
	"net"
	"net/netip"
	"sync"
	"time"
)

const (
	aiProxyHealthTTL = 300 * time.Second
	aiProxyHealthMax = 128
	aiProxyProbeTime = 500 * time.Millisecond
)

type aiHealthEntry struct {
	healthy bool
	expire  time.Time
}

type aiProxyHealth struct {
	mu      sync.Mutex
	entries map[netip.Addr]aiHealthEntry
	now     func() time.Time
	probe   func(netip.Addr) bool
}

func newAIProxyHealth() *aiProxyHealth {
	return &aiProxyHealth{
		entries: make(map[netip.Addr]aiHealthEntry),
		now:     time.Now,
		probe:   probeAIProxyTCP,
	}
}

func probeAIProxyTCP(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	conn, err := net.DialTimeout("tcp", net.JoinHostPort(ip.Unmap().String(), "443"), aiProxyProbeTime)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

func (h *aiProxyHealth) timeNow() time.Time {
	if h.now != nil {
		return h.now()
	}
	return time.Now()
}

func (h *aiProxyHealth) pruneLocked(now time.Time) {
	if len(h.entries) < aiProxyHealthMax {
		return
	}
	for ip, e := range h.entries {
		if !now.Before(e.expire) {
			delete(h.entries, ip)
		}
	}
	if len(h.entries) >= aiProxyHealthMax {
		var oldestIP netip.Addr
		var oldest time.Time
		for ip, e := range h.entries {
			if oldest.IsZero() || e.expire.Before(oldest) {
				oldest = e.expire
				oldestIP = ip
			}
		}
		delete(h.entries, oldestIP)
	}
}

func (h *aiProxyHealth) isDead(ip netip.Addr) bool {
	if h == nil || !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	now := h.timeNow()
	h.mu.Lock()
	defer h.mu.Unlock()
	e, ok := h.entries[ip]
	if !ok {
		return false
	}
	if !now.Before(e.expire) {
		delete(h.entries, ip)
		return false
	}
	return !e.healthy
}

func (h *aiProxyHealth) markDead(ip netip.Addr) {
	if h == nil || !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	now := h.timeNow()
	h.mu.Lock()
	h.pruneLocked(now)
	h.entries[ip] = aiHealthEntry{healthy: false, expire: now.Add(aiProxyHealthTTL)}
	h.mu.Unlock()
}

func (h *aiProxyHealth) markHealthy(ip netip.Addr) {
	if h == nil || !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	now := h.timeNow()
	h.mu.Lock()
	h.pruneLocked(now)
	h.entries[ip] = aiHealthEntry{healthy: true, expire: now.Add(aiProxyHealthTTL)}
	h.mu.Unlock()
}

func (h *aiProxyHealth) validate(ip netip.Addr) bool {
	if h == nil || !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	now := h.timeNow()
	h.mu.Lock()
	e, ok := h.entries[ip]
	if ok && now.Before(e.expire) {
		h.mu.Unlock()
		return e.healthy
	}
	probe := h.probe
	h.mu.Unlock()
	healthy := false
	if probe != nil {
		healthy = probe(ip)
	}
	h.mu.Lock()
	h.pruneLocked(now)
	h.entries[ip] = aiHealthEntry{healthy: healthy, expire: now.Add(aiProxyHealthTTL)}
	h.mu.Unlock()
	return healthy
}

func (e *Engine) aiProxyDead(ip netip.Addr) bool {
	if e == nil || e.aiHealth == nil {
		return false
	}
	return e.aiHealth.isDead(ip)
}

func (e *Engine) markAIProxyDead(ip netip.Addr) {
	if e == nil || e.aiHealth == nil {
		return
	}
	e.aiHealth.markDead(ip)
	if e.dns != nil {
		e.dns.purgeAICache()
	}
}

func (d *dnsResolver) purgeAICache() {
	d.mu.Lock()
	defer d.mu.Unlock()
	for key, entry := range d.cache {
		if len(entry.resp) < 12 {
			continue
		}
		name, _, ok := decodeDNSName(entry.resp, 12)
		if ok && isAISmartDNSDomain(name) {
			delete(d.cache, key)
		}
	}
}

func (e *Engine) markAIProxyHealthy(ip netip.Addr) {
	if e == nil || e.aiHealth == nil {
		return
	}
	e.aiHealth.markHealthy(ip)
}

func (e *Engine) validateAIProxy(ip netip.Addr) bool {
	if e == nil || e.aiHealth == nil {
		return true
	}
	return e.aiHealth.validate(ip)
}

func (e *Engine) filterDeadAIAnswers(resp []byte) ([]byte, bool) {
	if e == nil || e.aiHealth == nil {
		return resp, false
	}
	return filterDNSAnswersIPv4(resp, func(ip netip.Addr) bool {
		return !isUsablePublicIPv4(ip) || e.aiHealth.isDead(ip)
	})
}

func isUsablePublicIPv4(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	if !ip.Is4() {
		return false
	}
	if ip.IsUnspecified() || ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsMulticast() {
		return false
	}
	b := ip.As4()
	if b == [4]byte{255, 255, 255, 255} {
		return false
	}
	if b[0] == 100 && b[1] >= 64 && b[1] <= 127 {
		return false
	}
	if b[0] == 198 && (b[1] == 18 || b[1] == 19) {
		return false
	}
	return !(b[0] == 192 && b[1] == 0 && b[2] == 2)
}
