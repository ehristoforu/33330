package baseengine

import (
	"bytes"
	"context"
	"fmt"
	"net"
	"net/netip"
	"os"
	"strconv"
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

func normalizeDomainRule(raw string) string {
	s := strings.ToLower(strings.TrimSpace(raw))
	s = strings.TrimPrefix(s, "*.")
	s = strings.TrimPrefix(s, ".")
	s = strings.TrimSuffix(s, ".")
	return s
}

func matchDomainSuffix(host string, suffixes []string) bool {
	if host == "" {
		return false
	}
	for _, sfx := range suffixes {
		if host == sfx || strings.HasSuffix(host, "."+sfx) {
			return true
		}
	}
	return false
}

func isRUDomesticDomain(host string) bool {
	if host == "ru" || strings.HasSuffix(host, ".ru") || strings.HasSuffix(host, ".su") ||
		strings.HasSuffix(host, ".xn--p1ai") {
		return true
	}
	return matchDomainSuffix(host, ruDomesticSuffixes)
}

func (r *warpRouter) routeHost(host string) routeDecision {
	r.mu.Lock()
	defer r.mu.Unlock()
	h := normalizeHost(host)
	if h == "" {
		return routeNone
	}
	if matchDomainSuffix(h, r.bypass) {
		return routeBypass
	}
	if r.directOnly {
		return routeNone
	}
	if matchDomainSuffix(h, r.customSplit) {
		return routeWarp
	}
	if r.youtube && !isRUDomesticDomain(h) && isYouTubeEcosystem(h) {
		return routeWarp
	}
	if !isRUDomesticDomain(h) && isYouTubeEcosystem(h) && r.e != nil && r.e.deadCDNHost(h) {
		return routeWarp
	}
	if !isRUDomesticDomain(h) && matchDomainSuffix(h, r.defaultSplit) {
		return routeWarp
	}
	return routeNone
}

func (r *warpRouter) routeIP(ip netip.Addr, port int) routeDecision {
	if !ip.IsValid() {
		return routeNone
	}
	ip = ip.Unmap()
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsMulticast() || ip.IsUnspecified() {
		return routeNone
	}
	now := time.Now()
	r.mu.Lock()
	defer r.mu.Unlock()
	if exp, ok := r.bypassIPs[ip]; ok && now.Before(exp) {
		return routeBypass
	}
	if r.directOnly {
		return routeNone
	}
	if exp, ok := r.warpIPs[ip]; ok && now.Before(exp) {
		return routeWarp
	}
	if port == 853 {
		return routeWarp
	}
	return routeNone
}

func (r *warpRouter) routeFor(target targetAddr, host string) routeDecision {
	if d := r.routeHost(host); d != routeNone {
		return d
	}
	return r.routeIP(target.effectiveIP(), target.Port)
}

func (r *warpRouter) rememberWarpIP(ip netip.Addr) {
	if !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	r.mu.Lock()
	if len(r.warpIPs) > 8192 {
		r.warpIPs = make(map[netip.Addr]time.Time)
	}
	r.warpIPs[ip] = time.Now().Add(10 * time.Minute)
	r.mu.Unlock()
}

func (r *warpRouter) dialTCP(ctx context.Context, ip netip.Addr, port int) (net.Conn, error) {
	network := "tcp4"
	if ip.Is6() {
		network = "tcp6"
	}
	return r.dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), strconv.Itoa(port)))
}

func (r *warpRouter) dialUDP(ctx context.Context, ip netip.Addr, port int) (net.Conn, error) {
	network := "udp4"
	if ip.Is6() {
		network = "udp6"
	}
	return r.dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), strconv.Itoa(port)))
}

func (e *Engine) tryWarpTCP(client net.Conn, target targetAddr, initial []byte) bool {
	warp := e.warpRouter()
	if warp == nil || warp.dialer == nil || !warp.dialer.Ready() {
		return false
	}
	ip := target.effectiveIP()
	if !ip.IsValid() {
		return false
	}
	ctx, cancel := context.WithTimeout(e.ctx, 8*time.Second)
	defer cancel()
	remote, err := warp.dialTCP(ctx, ip, target.Port)
	if err != nil {
		e.logLimited("warptcp", "WARP split: TCP %s:%d: %v", ip, target.Port, err)
		return false
	}
	if _, err := remote.Write(initial); err != nil {
		_ = remote.Close()
		_ = client.Close()
		return true
	}
	e.relayGeneric(client, remote)
	return true
}

func (e *Engine) relayPlain(client net.Conn, target targetAddr, initial []byte) {
	remote, err := e.dialTCP(nil, nil, target)
	if err != nil {
		_ = client.Close()
		return
	}
	if _, err := remote.Write(initial); err != nil {
		_ = remote.Close()
		_ = client.Close()
		return
	}
	e.relay(client, remote, nil, nil)
}

func closeWriteConn(c net.Conn) {
	if cw, ok := c.(interface{ CloseWrite() error }); ok {
		_ = cw.CloseWrite()
	}
}

func (e *Engine) relayGeneric(client, remote net.Conn) {
	var once sync.Once
	closeBoth := func() {
		once.Do(func() {
			_ = remote.Close()
			_ = client.Close()
		})
	}
	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		if err := copyStream(remote, client, e.stats.addTx); err != nil {
			closeBoth()
			return
		}
		closeWriteConn(remote)
	}()
	go func() {
		defer wg.Done()
		if err := copyStream(client, remote, e.stats.addRx); err != nil {
			closeBoth()
			return
		}
		closeWriteConn(client)
	}()
	wg.Wait()
	closeBoth()
}
