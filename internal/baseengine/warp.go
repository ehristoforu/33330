package baseengine

import (
	"bytes"
	"fmt"
	"net/netip"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/awgmode"
)

type routeDecision int

const (
	routeNone routeDecision = iota
	routeWarp
	routeBypass
)

type warpRouter struct {
	e            *Engine
	dialer       *awgmode.WarpDialer
	mu           sync.Mutex
	warpIPs      map[netip.Addr]time.Time
	bypassIPs    map[netip.Addr]time.Time
	defaultSplit []string
	customSplit  []string
	bypass       []string
	youtube      bool
	directOnly   bool
}

func (e *Engine) watchWarpConfig() {
	path := strings.TrimSpace(e.cfg.WarpConfig)
	if path == "" {
		return
	}
	ticker := time.NewTicker(600 * time.Millisecond)
	defer ticker.Stop()
	var last []byte
	for {
		raw, err := os.ReadFile(path)
		if err == nil && len(bytes.TrimSpace(raw)) > 0 && !bytes.Equal(raw, last) {
			r := newWarpRouterFromRaw(e, e.cfg, raw)
			if r != nil {
				last = append(last[:0], raw...)
				e.setWarpRouter(r)
			}
		}
		select {
		case <-e.ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func newWarpRouter(e *Engine, cfg *Config) *warpRouter {
	path := strings.TrimSpace(cfg.WarpConfig)
	if path == "" {
		return nil
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		e.logf("WARP split: конфиг: %v", err)
		return nil
	}
	return newWarpRouterFromRaw(e, cfg, raw)
}

func newDirectRouter(e *Engine, cfg *Config) *warpRouter {
	rules := directBypassRules(cfg)
	if len(rules) == 0 {
		return nil
	}
	e.logf("Маршрутизация: домены напрямую · %d", len(rules))
	return &warpRouter{
		e:          e,
		bypassIPs:  make(map[netip.Addr]time.Time),
		bypass:     rules,
		directOnly: true,
	}
}

func directBypassRules(cfg *Config) []string {
	out := make([]string, 0, len(cfg.DirectDomains)+len(ruDomesticSuffixes)+3)
	seen := make(map[string]bool)
	add := func(raw string) {
		n := normalizeDomainRule(raw)
		if n == "" || seen[n] {
			return
		}
		seen[n] = true
		out = append(out, n)
	}
	for _, d := range cfg.DirectDomains {
		add(d)
	}
	if cfg.DirectRUDomains {
		add("ru")
		add("su")
		add("xn--p1ai")
		for _, d := range ruDomesticSuffixes {
			add(d)
		}
	}
	return out
}

func newWarpRouterFromRaw(e *Engine, cfg *Config, raw []byte) *warpRouter {
	awgCfg, err := awgmode.ParseConfig(raw)
	if err != nil {
		e.logLimited("warpcfg", "WARP split: конфиг: %v", err)
		return nil
	}
	dialer, err := awgmode.StartDialer(e.ctx, awgCfg, func(format string, args ...any) {
		msg := fmt.Sprintf(format, args...)
		switch {
		case strings.HasPrefix(msg, "PHASE|"), strings.HasPrefix(msg, "HANDSHAKE|"), strings.HasPrefix(msg, "STATS|"):
			return
		case strings.HasPrefix(msg, "LOG|endpoint ") && !strings.Contains(msg, ": "):
			return
		case strings.HasPrefix(msg, "LOG|"):
			msg = strings.TrimPrefix(msg, "LOG|")
		}
		if !strings.HasPrefix(msg, "WARP split: ") {
			msg = "WARP split: " + msg
		}
		e.logf("%s", msg)
	})
	if err != nil {
		e.logLimited("warpcfg", "WARP split: запуск: %v", err)
		return nil
	}
	r := &warpRouter{
		e:            e,
		dialer:       dialer,
		warpIPs:      make(map[netip.Addr]time.Time),
		bypassIPs:    make(map[netip.Addr]time.Time),
		defaultSplit: append([]string(nil), defaultWarpSplitSuffixes...),
		youtube:      cfg.WarpYoutube,
	}
	for _, d := range cfg.WarpSplitDomains {
		if n := normalizeDomainRule(d); n != "" {
			r.customSplit = append(r.customSplit, n)
		}
	}
	bypassSeen := make(map[string]bool, len(r.bypass))
	for _, d := range cfg.WarpBypassDomains {
		if n := normalizeDomainRule(d); n != "" {
			if !bypassSeen[n] {
				bypassSeen[n] = true
				r.bypass = append(r.bypass, n)
			}
		}
	}
	for _, d := range directBypassRules(cfg) {
		if !bypassSeen[d] {
			bypassSeen[d] = true
			r.bypass = append(r.bypass, d)
		}
	}
	if len(r.customSplit) > 0 {
		e.logf("WARP split: домены через WARP: %s", strings.Join(r.customSplit, ", "))
	}
	if len(r.bypass) > 0 {
		e.logf("WARP split: напрямую: %s", strings.Join(r.bypass, ", "))
	}
	if r.youtube {
		e.logf("WARP split: YouTube через WARP")
	}
	return r
}

func (r *warpRouter) close() {
	if r == nil || r.dialer == nil {
		return
	}
	r.dialer.Close()
}
