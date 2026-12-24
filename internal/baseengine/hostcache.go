package baseengine

import (
	"strings"
	"time"
)

func (e *Engine) hostCacheCount() uint64 {
	e.hostMu.Lock()
	defer e.hostMu.Unlock()
	return uint64(len(e.hosts))
}

func hostCacheKeys(host string) []string {
	h := normalizeHost(host)
	if h == "" {
		return nil
	}
	keys := []string{h}
	for _, sfx := range []string{"googlevideo.com", "ytimg.com", "ggpht.com"} {
		if strings.HasSuffix(h, "."+sfx) {
			keys = append(keys, "*."+sfx)
			break
		}
	}
	return keys
}

func parentHostKeys(host string) []string {
	h := normalizeHost(host)
	if h == "" {
		return nil
	}
	var out []string
	for i := 0; i < 3; i++ {
		dot := strings.IndexByte(h, '.')
		if dot <= 0 {
			break
		}
		h = h[dot+1:]
		if !strings.Contains(h, ".") {
			break
		}
		out = append(out, h)
	}
	return out
}

func (e *Engine) hostCacheGet(host string) (int, bool) {
	if !e.cfg.HostCache || host == "" {
		return 0, false
	}
	keys := hostCacheKeys(host)
	e.hostMu.Lock()
	defer e.hostMu.Unlock()
	now := time.Now()
	for _, key := range keys {
		entry, ok := e.hosts[key]
		if !ok || now.After(entry.expire) {
			continue
		}
		return entry.groupID, true
	}
	for _, parent := range parentHostKeys(host) {
		entry, ok := e.hosts[parent]
		if !ok || now.After(entry.expire) {
			continue
		}
		return entry.groupID, true
	}
	return 0, false
}

func (e *Engine) hostCachePut(host string, groupID int) {
	if !e.cfg.HostCache || host == "" {
		return
	}
	ttl := e.cfg.CacheTTL
	if ttl <= 0 {
		ttl = 600
	}
	keys := hostCacheKeys(host)
	e.hostMu.Lock()
	if len(e.hosts) > 4096 {
		e.hosts = make(map[string]hostCacheEntry)
	}
	expire := time.Now().Add(time.Duration(ttl) * time.Second)
	for _, key := range keys {
		e.hosts[key] = hostCacheEntry{groupID: groupID, expire: expire}
	}
	e.hostMu.Unlock()
}
