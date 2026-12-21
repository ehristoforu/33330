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
	cfg      *Config
	stats    *Stats
	ctx      context.Context
	cancel   context.CancelFunc
	autoTTL  *autoTTLCache
	sem      chan struct{}
	hostMu   sync.Mutex
	hosts    map[string]hostCacheEntry
	tun      *tunRuntime
	dns      *dnsResolver
	udp      *udpManager
	warp     *warpRouter
	rotate   uint64
	stopOnce sync.Once
}

func NewEngine(cfg *Config) *Engine {
	ctx, cancel := context.WithCancel(context.Background())
	e := &Engine{
		cfg:    cfg,
		stats:  newStats(cfg, Version),
		ctx:    ctx,
		cancel: cancel,
		sem:    make(chan struct{}, cfg.MaxOpen),
		hosts:  make(map[string]hostCacheEntry),
	}
	e.autoTTL = newAutoTTLCache(e.stats)
	e.dns = newDNSResolver(cfg, e)
	e.udp = newUDPManager(cfg, e)
	e.warp = newWarpRouter(e, cfg)
	e.stats.hostCacheSize = e.hostCacheCount
	return e
}

func (e *Engine) logf(format string, args ...any) {
	fmt.Printf("[base] "+format+"\n", args...)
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
	return e.stats.JSON()
}

func (e *Engine) Done() <-chan struct{} {
	return e.ctx.Done()
}

func (e *Engine) Stop() {
	e.stopOnce.Do(func() {
		e.cancel()
		e.autoTTL.close()
		if e.warp != nil {
			e.warp.close()
		}
		if e.tun != nil {
			e.tun.close()
		}
		if e.udp != nil {
			e.udp.close()
		}
	})
}

func (e *Engine) hostCacheCount() uint64 {
	e.hostMu.Lock()
	defer e.hostMu.Unlock()
	return uint64(len(e.hosts))
}

func (e *Engine) hostCacheGet(host string) (int, bool) {
	if !e.cfg.HostCache || host == "" {
		return 0, false
	}
	e.hostMu.Lock()
	defer e.hostMu.Unlock()
	entry, ok := e.hosts[host]
	if !ok || time.Now().After(entry.expire) {
		return 0, false
	}
	return entry.groupID, true
}

func (e *Engine) hostCachePut(host string, groupID int) {
	if !e.cfg.HostCache || host == "" {
		return
	}
	ttl := e.cfg.CacheTTL
	if ttl <= 0 {
		ttl = 600
	}
	e.hostMu.Lock()
	if len(e.hosts) > 4096 {
		e.hosts = make(map[string]hostCacheEntry)
	}
	e.hosts[host] = hostCacheEntry{groupID: groupID, expire: time.Now().Add(time.Duration(ttl) * time.Second)}
	e.hostMu.Unlock()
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
			if g.ID == cached && !tried[g.ID] && (g.Detect == 0 || (failure != 0 && g.Detect&failure != 0)) {
				if e.matchTCPFilters(g, dst, port, buf, host) {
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
	for _, g := range order {
		if tried[g.ID] {
			continue
		}
		if failure == 0 {
			if g.Detect != 0 {
				continue
			}
		} else if g.Detect != 0 && g.Detect&failure == 0 {
			continue
		}
		if e.matchTCPFilters(g, dst, port, buf, host) {
			return g
		}
	}
	return nil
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
		if mask&ProtoQUIC != 0 && isQUICInitial(payload) {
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
