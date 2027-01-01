package baseengine

import (
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"
)

type dnsCacheEntry struct {
	resp    []byte
	expires time.Time
}

type dnsResolver struct {
	cfg            *Config
	e              *Engine
	upstreams      []string
	mu             sync.Mutex
	cache          map[string]dnsCacheEntry
	dohMu          sync.Mutex
	dohDead        map[string]time.Time
	logMu          sync.Mutex
	lastLog        time.Time
	youtubeDohOnce sync.Once
	generalDohOnce sync.Once
	hostMu         sync.Mutex
	hostIPs        map[string]hostIPEntry
	pinMu          sync.Mutex
	pinnedMedia    map[string]dnsPinEntry
	degradedMedia  map[netip.Addr]time.Time
	ftMu           sync.Mutex
	ftCache        map[string]dnsCacheEntry
}

type dnsPinEntry struct {
	ip     netip.Addr
	expire time.Time
}

type hostIPEntry struct {
	ips    []netip.Addr
	expire time.Time
}

var publicDNS = []string{"1.1.1.1:53", "8.8.8.8:53", "77.88.8.8:53", "9.9.9.9:53"}

func newDNSResolver(cfg *Config, e *Engine) *dnsResolver {
	var list []string
	seen := make(map[string]bool)
	add := func(s string) {
		s = normalizeDNSServer(s)
		if s == "" || seen[s] || isLoopbackDNS(s) || strings.HasPrefix(s, "198.18.") {
			return
		}
		seen[s] = true
		list = append(list, s)
	}
	for _, s := range cfg.DNSServers {
		add(s)
	}
	for _, s := range publicDNS {
		add(s)
	}
	if len(list) == 0 {
		list = append(list, publicDNS...)
	}
	return &dnsResolver{
		cfg:           cfg,
		e:             e,
		upstreams:     list,
		cache:         make(map[string]dnsCacheEntry),
		dohDead:       make(map[string]time.Time),
		hostIPs:       make(map[string]hostIPEntry),
		pinnedMedia:   make(map[string]dnsPinEntry),
		degradedMedia: make(map[netip.Addr]time.Time),
		ftCache:       make(map[string]dnsCacheEntry),
	}
}

func normalizeDNSServer(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	if strings.HasPrefix(s, "[") {
		if strings.Contains(s, "]:") {
			return s
		}
		return strings.Trim(s, "[]") + ":53"
	}
	if strings.Count(s, ":") > 1 {
		return "[" + s + "]:53"
	}
	if !strings.Contains(s, ":") {
		return s + ":53"
	}
	return s
}

func isLoopbackDNS(s string) bool {
	host, _, err := net.SplitHostPort(s)
	if err != nil {
		host = strings.Trim(s, "[]")
	}
	host = strings.Trim(host, "[]")
	return host == "127.0.0.1" || host == "::1" || strings.EqualFold(host, "localhost")
}

func (d *dnsResolver) logLimited(format string, args ...any) {
	d.logMu.Lock()
	if time.Since(d.lastLog) < 5*time.Second {
		d.logMu.Unlock()
		return
	}
	d.lastLog = time.Now()
	d.logMu.Unlock()
	d.e.logf(format, args...)
}

func (d *dnsResolver) cacheKey(query []byte) string {
	if len(query) <= 2 {
		return ""
	}
	return string(query[2:])
}

func suppressQTypeFor(cfg *Config, qtype uint16) bool {
	suppressAAAA := cfg == nil || !cfg.IPv6
	switch qtype {
	case 28:
		return suppressAAAA
	case 64, 65:
		return suppressAAAA || cfgHasDropQuic(cfg)
	}
	return false
}

func cfgHasDropQuic(cfg *Config) bool {
	if cfg == nil {
		return false
	}
	for _, g := range cfg.Groups {
		if g != nil && g.DropQuic {
			return true
		}
	}
	return false
}

func (d *dnsResolver) suppressQType(qtype uint16) bool {
	return suppressQTypeFor(d.cfg, qtype)
}
