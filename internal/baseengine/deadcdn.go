package baseengine

import (
	"strings"
	"sync"
	"time"
)

const (
	deadCDNTTL   = 10 * time.Minute
	deadCDNMax   = 64
	videoCDNHost = ".googlevideo.com"
)

type deadCDNTracker struct {
	mu      sync.Mutex
	entries map[string]time.Time
	ttl     time.Duration
}

func newDeadCDNTracker() *deadCDNTracker {
	return &deadCDNTracker{
		entries: make(map[string]time.Time),
		ttl:     deadCDNTTL,
	}
}

func videoCDNCluster(host string) string {
	h := normalizeHost(host)
	if h == "" {
		return ""
	}
	if !strings.HasSuffix(h, videoCDNHost) && !strings.HasSuffix(h, ".youtube.com") &&
		!strings.HasSuffix(h, ".ytimg.com") && !strings.HasSuffix(h, ".ggpht.com") {
		return ""
	}
	if strings.HasSuffix(h, videoCDNHost) {
		if idx := strings.Index(h, "---"); idx >= 0 {
			rest := h[idx+3:]
			if dot := strings.IndexByte(rest, '.'); dot > 0 {
				rest = rest[:dot]
			}
			if strings.HasPrefix(rest, "sn-") {
				return rest
			}
			if rest != "" {
				return "sn-" + rest
			}
		}
		if dot := strings.IndexByte(h, '.'); dot > 0 {
			return "gv-" + h[:dot]
		}
	}
	return h
}

func (d *deadCDNTracker) mark(host string, now time.Time) bool {
	if d == nil {
		return false
	}
	key := videoCDNCluster(host)
	if key == "" {
		return false
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if len(d.entries) >= deadCDNMax {
		for k, until := range d.entries {
			if !now.Before(until) {
				delete(d.entries, k)
			}
		}
		if len(d.entries) >= deadCDNMax {
			d.entries = make(map[string]time.Time)
		}
	}
	d.entries[key] = now.Add(d.ttl)
	return true
}

func (d *deadCDNTracker) dead(host string, now time.Time) bool {
	if d == nil {
		return false
	}
	key := videoCDNCluster(host)
	if key == "" {
		return false
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	until, ok := d.entries[key]
	if !ok {
		return false
	}
	if !now.Before(until) {
		delete(d.entries, key)
		return false
	}
	return true
}

func (d *deadCDNTracker) clear(host string) {
	if d == nil {
		return
	}
	key := videoCDNCluster(host)
	if key == "" {
		return
	}
	d.mu.Lock()
	delete(d.entries, key)
	d.mu.Unlock()
}

func (d *deadCDNTracker) size() int {
	if d == nil {
		return 0
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return len(d.entries)
}

func (e *Engine) markDeadCDN(host string) {
	if e == nil || e.deadCDN == nil {
		return
	}
	e.deadCDN.mark(host, time.Now())
}

func (e *Engine) clearDeadCDN(host string) {
	if e == nil || e.deadCDN == nil {
		return
	}
	e.deadCDN.clear(host)
}

func (e *Engine) deadCDNHost(host string) bool {
	if e == nil || e.deadCDN == nil {
		return false
	}
	return e.deadCDN.dead(host, time.Now())
}
