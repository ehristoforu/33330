package baseengine

import (
	"strings"
	"sync"
	"time"
)

const (
	ggcHostTTL   = 10 * time.Minute
	ggcHostLimit = 32
)

type ggcHostEntry struct {
	cluster string
	host    string
	expire  time.Time
}

type ggcTracker struct {
	mu      sync.Mutex
	entries []ggcHostEntry
	now     func() time.Time
}

func newGGCTracker() *ggcTracker {
	return &ggcTracker{now: time.Now}
}

func ggcClusterKey(host string) (string, string, bool) {
	clean := normalizeHostASCII(host)
	if len(clean) == 0 || len(clean) > 128 || !strings.HasSuffix(clean, ".googlevideo.com") {
		return "", "", false
	}
	for i := 0; i < len(clean); i++ {
		ch := clean[i]
		if (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '.' || ch == '-' {
			continue
		}
		return "", "", false
	}
	idx := strings.Index(clean, "---sn-")
	if idx < 0 {
		return "", "", false
	}
	rest := clean[idx+3:]
	if rest == "" {
		return "", "", false
	}
	return "sn-" + rest, clean, true
}

func (g *ggcTracker) record(host string) bool {
	if g == nil {
		return false
	}
	cluster, clean, ok := ggcClusterKey(host)
	if !ok {
		return false
	}
	now := g.timeNow()
	g.mu.Lock()
	defer g.mu.Unlock()
	kept := g.entries[:0]
	for _, e := range g.entries {
		if now.Before(e.expire) && e.cluster != cluster {
			kept = append(kept, e)
		}
	}
	if len(kept) >= ggcHostLimit {
		kept = kept[len(kept)-ggcHostLimit+1:]
	}
	g.entries = append(kept, ggcHostEntry{cluster: cluster, host: clean, expire: now.Add(ggcHostTTL)})
	return true
}

func (g *ggcTracker) snapshot(max int) []string {
	if g == nil {
		return nil
	}
	if max <= 0 || max > ggcHostLimit {
		max = ggcHostLimit
	}
	now := g.timeNow()
	g.mu.Lock()
	defer g.mu.Unlock()
	out := make([]string, 0, max)
	for i := len(g.entries) - 1; i >= 0 && len(out) < max; i-- {
		if now.Before(g.entries[i].expire) {
			out = append(out, g.entries[i].host)
		}
	}
	return out
}

func (g *ggcTracker) clear() {
	if g == nil {
		return
	}
	g.mu.Lock()
	g.entries = g.entries[:0]
	g.mu.Unlock()
}

func (g *ggcTracker) size() int {
	if g == nil {
		return 0
	}
	now := g.timeNow()
	g.mu.Lock()
	defer g.mu.Unlock()
	n := 0
	for _, e := range g.entries {
		if now.Before(e.expire) {
			n++
		}
	}
	return n
}

func (g *ggcTracker) timeNow() time.Time {
	if g.now != nil {
		return g.now()
	}
	return time.Now()
}

func (e *Engine) recordGGCHost(host string) {
	if e == nil || e.ggc == nil {
		return
	}
	e.ggc.record(host)
}

func (e *Engine) observedGGCHosts(max int) []string {
	if e == nil || e.ggc == nil {
		return nil
	}
	return e.ggc.snapshot(max)
}
