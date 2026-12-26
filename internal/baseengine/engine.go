package baseengine

import (
	"context"
	"fmt"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const Version = "2.0.0"

type hostCacheEntry struct {
	groupID int
	expire  time.Time
}

type Engine struct {
	cfg       *Config
	stats     *Stats
	ctx       context.Context
	cancel    context.CancelFunc
	autoTTL   *autoTTLCache
	sem       chan struct{}
	hostMu    sync.Mutex
	hosts     map[string]hostCacheEntry
	logMu     sync.Mutex
	lastLogs  map[string]time.Time
	tun       *tunRuntime
	dns       *dnsResolver
	udp       *udpManager
	deadIPs   *deadIPTracker
	deadCDN   *deadCDNTracker
	deadCDNIP *deadCDNIPTracker
	flows     *flowInspector
	ruleMu    sync.Mutex
	ruleIPs   map[netip.Addr]domainRuleIP
	preferred *preferredTracker
	ggc       *ggcTracker
	aiHealth  *aiProxyHealth
	warp      atomic.Pointer[warpRouter]
	rotate    uint64
	stopOnce  sync.Once
	ytProxy   atomic.Pointer[netip.Addr]
	ytMu      sync.Mutex
	ytBusy    bool
	ytLastTry time.Time
	ytDead    map[netip.Addr]time.Time
}

func NewEngine(cfg *Config) *Engine {
	ctx, cancel := context.WithCancel(context.Background())
	e := &Engine{
		cfg:      cfg,
		stats:    newStats(cfg, Version),
		ctx:      ctx,
		cancel:   cancel,
		sem:      make(chan struct{}, cfg.MaxOpen),
		hosts:    make(map[string]hostCacheEntry),
		lastLogs: make(map[string]time.Time),
	}
	e.autoTTL = newAutoTTLCache(e.stats)
	e.dns = newDNSResolver(cfg, e)
	e.deadCDN = newDeadCDNTracker()
	e.deadCDNIP = newDeadCDNIPTracker()
	e.ruleIPs = make(map[netip.Addr]domainRuleIP)
	e.preferred = newPreferredTracker()
	e.ggc = newGGCTracker()
	e.aiHealth = newAIProxyHealth()
	e.stats.ggcCount = func() uint64 { return uint64(e.ggc.size()) }
	e.udp = newUDPManager(cfg, e)
	e.stats.hostCacheSize = e.hostCacheCount
	if cfg.WarpConfig == "" && (len(cfg.DirectDomains) > 0 || cfg.DirectRUDomains) {
		e.setWarpRouter(newDirectRouter(e, cfg))
	}
	go e.watchWarpConfig()
	return e
}

func (e *Engine) logf(format string, args ...any) {
	fmt.Printf("[base] "+format+"\n", args...)
}

func (e *Engine) logLimited(key, format string, args ...any) {
	e.logMu.Lock()
	if last, ok := e.lastLogs[key]; ok && time.Since(last) < 5*time.Second {
		e.logMu.Unlock()
		return
	}
	if len(e.lastLogs) > 128 {
		now := time.Now()
		for k, at := range e.lastLogs {
			if now.Sub(at) > 30*time.Second {
				delete(e.lastLogs, k)
			}
		}
	}
	e.lastLogs[key] = time.Now()
	e.logMu.Unlock()
	e.logf(format, args...)
}

func (e *Engine) acquire() bool {
	select {
	case e.sem <- struct{}{}:
		return true
	case <-e.ctx.Done():
		return false
	}
}

func (e *Engine) release() {
	select {
	case <-e.sem:
	default:
	}
}

func (e *Engine) StatsJSON() string {
	base := e.stats.JSON()
	if len(base) < 2 || base[len(base)-1] != '}' {
		return base
	}
	return base[:len(base)-1] + `,"flows":` + e.FlowsJSON(16) + "}"
}

func (e *Engine) Done() <-chan struct{} {
	return e.ctx.Done()
}

func (e *Engine) warpRouter() *warpRouter {
	return e.warp.Load()
}

func (e *Engine) setWarpRouter(r *warpRouter) {
	old := e.warp.Swap(r)
	if old != nil && old != r {
		old.close()
	}
}

func (e *Engine) Stop() {
	e.stopOnce.Do(func() {
		e.cancel()
		e.autoTTL.close()
		if r := e.warp.Swap(nil); r != nil {
			r.close()
		}
		if e.tun != nil {
			e.tun.close()
		}
		if e.udp != nil {
			e.udp.close()
		}
	})
}

func groupMatchesPort(g *Group, port int) bool {
	if len(g.Ports) > 0 {
		for _, p := range g.Ports {
			if int(p) == port {
				return true
			}
		}
		return false
	}
	if g.PortFrom != 0 && (port < int(g.PortFrom) || port > int(g.PortTo)) {
		return false
	}
	return true
}

func (e *Engine) matchTCPFilters(g *Group, dst netip.Addr, port int, buf []byte, host string) bool {
	if !groupMatchesPort(g, port) {
		return false
	}
	if g.Proto&ProtoIPv4 != 0 && !dst.Unmap().Is4() {
		return false
	}
	proto := g.Proto
	if proto&ProtoUDP != 0 {
		return false
	}
	check := proto &^ ProtoIPv4
	if check == 0 {
		if len(g.Hosts) == 0 {
			return true
		}
	} else {
		matched := false
		if check&ProtoHTTP != 0 && isHTTPRequest(buf) {
			matched = true
		}
		if !matched && check&ProtoHTTPS != 0 && isTLSClientHello(buf) {
			matched = true
		}
		if !matched {
			return false
		}
	}
	if len(g.Hosts) > 0 {
		if host == "" || !hostMatches(g.Hosts, host) {
			return false
		}
	}
	return true
}

func (e *Engine) selectTCPGroup(dst netip.Addr, port int, buf []byte, host string, tried map[int]bool, failure int) *Group {
	if cached, ok := e.hostCacheGet(host); ok {
		for _, g := range e.cfg.Groups {
			if g.ID == cached && !tried[g.ID] && (g.Detect == 0 || failure != 0) {
				if e.matchTCPFilters(g, dst, port, buf, host) {
					e.stats.hostCacheHit()
					return g
				}
			}
		}
	}
	if failure == 0 {
		if promoted := e.preferredGroup(); promoted >= 0 && !tried[promoted] {
			for _, g := range e.cfg.Groups {
				if g.ID == promoted && g.Detect == 0 && e.matchTCPFilters(g, dst, port, buf, host) {
					e.stats.hostCacheHit()
					return g
				}
			}
		}
	}
	order := e.cfg.Groups
	if e.cfg.Circular && failure == 0 && len(order) > 0 {
		start := int(atomic.AddUint64(&e.rotate, 1)-1) % len(order)
		order = append(append([]*Group{}, order[start:]...), order[:start]...)
	}
	pick := func(match func(*Group) bool) *Group {
		for _, g := range order {
			if tried[g.ID] || !match(g) {
				continue
			}
			if e.matchTCPFilters(g, dst, port, buf, host) {
				return g
			}
		}
		return nil
	}
	if failure == 0 {
		return pick(func(g *Group) bool { return g.Detect == 0 })
	}
	if g := pick(func(g *Group) bool { return g.Detect&failure != 0 }); g != nil {
		return g
	}
	if failure == DetectConn {
		if g := pick(func(g *Group) bool { return g.Detect != 0 }); g != nil {
			return g
		}
	}
	return pick(func(g *Group) bool { return g.Detect == 0 })
}

func (e *Engine) hasCascade(dst netip.Addr, port int, buf []byte, host string, current int) bool {
	for _, g := range e.cfg.Groups {
		if g.ID == current || g.Detect == 0 {
			continue
		}
		if e.matchTCPFilters(g, dst, port, buf, host) {
			return true
		}
	}
	return false
}

func (e *Engine) selectUDPGroup(port int, dst netip.Addr, payload []byte) *Group {
	for _, g := range e.cfg.Groups {
		if g.Detect != 0 {
			continue
		}
		if !groupMatchesPort(g, port) {
			continue
		}
		if g.Proto&ProtoIPv4 != 0 && !dst.Unmap().Is4() {
			continue
		}
		if g.Proto&(ProtoTCP|ProtoHTTP|ProtoHTTPS) != 0 {
			continue
		}
		mask := g.Proto & (ProtoQUIC | ProtoDiscord)
		if mask == 0 {
			if g.Proto == 0 || g.Proto&ProtoUDP != 0 || g.Proto == ProtoIPv4 {
				return g
			}
			continue
		}
		if mask&ProtoQUIC != 0 && (isQUICInitial(payload) || (port == 443 && isQUICLongHeader(payload))) {
			return g
		}
		if mask&ProtoDiscord != 0 && isDiscordSTUN(payload) {
			return g
		}
	}
	return nil
}

func normalizeHost(host string) string {
	return strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
}
