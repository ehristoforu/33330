package baseengine

import (
	"context"
	"fmt"
	"net/netip"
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
