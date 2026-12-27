package baseengine

import (
	"net/netip"
	"sync"
	"time"
)

const (
	deadCDNIPTTL         = 300 * time.Second
	deadCDNIPMax         = 128
	deadCDNIPStrikeTTL   = 60 * time.Second
	deadCDNIPProven      = 300 * time.Second
	deadCDNIPStrikeLimit = 2
)

type deadCDNIPStrike struct {
	count int
	last  time.Time
}

type deadCDNIPTracker struct {
	mu      sync.Mutex
	dead    map[netip.Addr]time.Time
	strikes map[netip.Addr]deadCDNIPStrike
	proven  map[netip.Addr]time.Time
}

func newDeadCDNIPTracker() *deadCDNIPTracker {
	return &deadCDNIPTracker{
		dead:    make(map[netip.Addr]time.Time),
		strikes: make(map[netip.Addr]deadCDNIPStrike),
		proven:  make(map[netip.Addr]time.Time),
	}
}

func deadCDNHost(host string) bool {
	h := normalizeHost(host)
	return h == "googlevideo.com" || stringsHasSuffix(h, ".googlevideo.com")
}

func stringsHasSuffix(s, suffix string) bool {
	return len(s) >= len(suffix) && s[len(s)-len(suffix):] == suffix
}

func (t *deadCDNIPTracker) noteFailure(ip netip.Addr, now time.Time) bool {
	if t == nil || !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	if !ip.Is4() || ip.IsLoopback() || ip.IsPrivate() || ip.IsUnspecified() {
		return false
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if until, ok := t.dead[ip]; ok && now.Before(until) {
		return false
	}
	if provenUntil, ok := t.proven[ip]; ok && now.Before(provenUntil) {
		strike := t.strikes[ip]
		if now.Sub(strike.last) > deadCDNIPStrikeTTL {
			strike = deadCDNIPStrike{count: 0, last: now}
		}
		strike.count++
		strike.last = now
		if strike.count < deadCDNIPStrikeLimit {
			t.strikes[ip] = strike
			return false
		}
		delete(t.strikes, ip)
	} else {
		delete(t.strikes, ip)
	}
	if len(t.dead) >= deadCDNIPMax {
		for k, until := range t.dead {
			if !now.Before(until) {
				delete(t.dead, k)
			}
		}
		if len(t.dead) >= deadCDNIPMax {
			t.dead = make(map[netip.Addr]time.Time)
		}
	}
	t.dead[ip] = now.Add(deadCDNIPTTL)
	return true
}

func (t *deadCDNIPTracker) deadIP(ip netip.Addr, now time.Time) bool {
	if t == nil || !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	t.mu.Lock()
	defer t.mu.Unlock()
	until, ok := t.dead[ip]
	if !ok {
		return false
	}
	if !now.Before(until) {
		delete(t.dead, ip)
		return false
	}
	return true
}

func (t *deadCDNIPTracker) markOK(ip netip.Addr, now time.Time) {
	if t == nil || !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	t.mu.Lock()
	delete(t.dead, ip)
	delete(t.strikes, ip)
	t.proven[ip] = now.Add(deadCDNIPProven)
	if len(t.proven) > deadCDNIPMax*4 {
		for k, until := range t.proven {
			if !now.Before(until) {
				delete(t.proven, k)
			}
		}
	}
	t.mu.Unlock()
}

func (e *Engine) noteDeadCDNFailure(host string, ip netip.Addr) bool {
	if e == nil || e.deadCDNIP == nil || !deadCDNHost(host) {
		return false
	}
	if e.deadCDNIP.noteFailure(ip, time.Now()) {
		e.logLimited("deadcdn", "Маршрут: мёртвый видео-CDN IP %s · быстрый отказ 300 с", ip)
		return true
	}
	return false
}

func (e *Engine) isDeadCDNIP(ip netip.Addr) bool {
	if e == nil || e.deadCDNIP == nil {
		return false
	}
	return e.deadCDNIP.deadIP(ip, time.Now())
}

func (e *Engine) clearDeadCDNIP(ip netip.Addr) {
	if e == nil || e.deadCDNIP == nil {
		return
	}
	e.deadCDNIP.markOK(ip, time.Now())
}
