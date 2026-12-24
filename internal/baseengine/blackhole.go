package baseengine

import (
	"net/netip"
	"sync"
	"time"
)

const (
	synDeadBurstDedup     = 1800 * time.Millisecond
	synDeadTTL            = 15 * time.Second
	tlsBlackholeTTL       = 45 * time.Second
	synDeadProvenWindow   = 180 * time.Second
	synDeadStrikesDefault = 2
	synDeadStrikesProven  = 4
	deadIPTrackerCap      = 2048
)

type deadIPEntry struct {
	strikes         int
	lastStrike      time.Time
	quarantineUntil time.Time
	provenUntil     time.Time
}

type deadIPTracker struct {
	mu      sync.Mutex
	entries map[netip.Addr]deadIPEntry
}

func newDeadIPTracker() *deadIPTracker {
	return &deadIPTracker{entries: make(map[netip.Addr]deadIPEntry)}
}

func (t *deadIPTracker) quarantineDuration(ip netip.Addr, now time.Time) time.Duration {
	entry, ok := t.entries[ip]
	if !ok || !now.Before(entry.quarantineUntil) {
		return 0
	}
	return entry.quarantineUntil.Sub(now)
}

func (t *deadIPTracker) quarantined(ip netip.Addr, now time.Time) bool {
	if !ip.IsValid() {
		return false
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	entry, ok := t.entries[ip.Unmap()]
	if !ok {
		return false
	}
	if entry.quarantineUntil.After(now) {
		return true
	}
	if !entry.quarantineUntil.IsZero() && !entry.provenUntil.After(now) {
		delete(t.entries, ip.Unmap())
	}
	return false
}

func (t *deadIPTracker) strikeTTL(ip netip.Addr, now time.Time, ttl time.Duration) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(t.entries) >= deadIPTrackerCap {
		t.pruneLocked(now)
	}
	entry := t.entries[ip]
	if now.Sub(entry.lastStrike) < synDeadBurstDedup {
		return false
	}
	entry.lastStrike = now
	entry.strikes++
	threshold := synDeadStrikesDefault
	if now.Before(entry.provenUntil) {
		threshold = synDeadStrikesProven
	}
	if entry.strikes >= threshold {
		entry.quarantineUntil = now.Add(ttl)
		entry.strikes = 0
		t.entries[ip] = entry
		return true
	}
	t.entries[ip] = entry
	return false
}

func (t *deadIPTracker) noteSynTimeout(ip netip.Addr, now time.Time) bool {
	return t.strikeTTL(ip, now, synDeadTTL)
}

func (t *deadIPTracker) noteTLSBlackhole(ip netip.Addr, now time.Time) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(t.entries) >= deadIPTrackerCap {
		t.pruneLocked(now)
	}
	entry := t.entries[ip]
	if entry.quarantineUntil.After(now) {
		return false
	}
	entry.lastStrike = now
	entry.quarantineUntil = now.Add(tlsBlackholeTTL)
	entry.strikes = 0
	t.entries[ip] = entry
	return true
}

func (t *deadIPTracker) markOK(ip netip.Addr, now time.Time) {
	if !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	t.mu.Lock()
	entry := t.entries[ip]
	entry.strikes = 0
	entry.provenUntil = now.Add(synDeadProvenWindow)
	entry.quarantineUntil = time.Time{}
	t.entries[ip] = entry
	t.mu.Unlock()
}

func (t *deadIPTracker) pruneLocked(now time.Time) {
	for ip, entry := range t.entries {
		if entry.quarantineUntil.Before(now) && entry.provenUntil.Before(now) &&
			now.Sub(entry.lastStrike) > synDeadProvenWindow {
			delete(t.entries, ip)
		}
	}
	if len(t.entries) < deadIPTrackerCap {
		return
	}
	for ip := range t.entries {
		delete(t.entries, ip)
		if len(t.entries) < deadIPTrackerCap/2 {
			break
		}
	}
}

func (t *deadIPTracker) count() int {
	t.mu.Lock()
	defer t.mu.Unlock()
	return len(t.entries)
}
