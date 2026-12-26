package baseengine

import (
	"context"
	"net/netip"
	"sync"
	"time"
)

const (
	youtubeRescueCooldown = 20 * time.Second
	youtubeRescueTimeout  = 5200 * time.Millisecond
	youtubeRescueMinBytes = 24 * 1024
	youtubeRescueProxies  = 3
	youtubeProxyDeadTTL   = 5 * time.Minute
)

func (e *Engine) youtubeProxyIP() netip.Addr {
	if e == nil {
		return netip.Addr{}
	}
	if p := e.ytProxy.Load(); p != nil {
		if p.IsValid() {
			return p.Unmap()
		}
		return netip.Addr{}
	}
	if e.cfg != nil && e.cfg.YouTubeProxyIP.IsValid() {
		return e.cfg.YouTubeProxyIP.Unmap()
	}
	return netip.Addr{}
}

func (e *Engine) setYouTubeProxyIP(ip netip.Addr) {
	if e == nil || !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	e.ytProxy.Store(&ip)
	if e.deadCDNIP != nil {
		e.clearDeadCDNIP(ip)
	}
	if e.dns != nil {
		e.dns.clearMediaDegraded(ip)
		e.dns.purgeYouTubeCache()
	}
}

func (e *Engine) isYouTubeProxyTarget(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	proxy := e.youtubeProxyIP()
	return proxy.IsValid() && proxy == ip.Unmap()
}

func (e *Engine) proxyRecentlyFailed(ip netip.Addr) bool {
	if e == nil || !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	now := time.Now()
	e.ytMu.Lock()
	defer e.ytMu.Unlock()
	until, ok := e.ytDead[ip]
	if !ok {
		return false
	}
	if !now.Before(until) {
		delete(e.ytDead, ip)
		return false
	}
	return true
}

func (e *Engine) invalidateYouTubeProxy(ip netip.Addr) {
	if e == nil || !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	if e.youtubeProxyIP() != ip {
		return
	}
	cleared := netip.Addr{}
	e.ytProxy.Store(&cleared)
	e.ytMu.Lock()
	if e.ytDead == nil {
		e.ytDead = make(map[netip.Addr]time.Time)
	}
	e.ytDead[ip] = time.Now().Add(youtubeProxyDeadTTL)
	e.ytLastTry = time.Time{}
	e.ytMu.Unlock()
	if e.dns != nil {
		e.dns.purgeYouTubeCache()
	}
	e.logf("YouTube: прокси %s не отвечает, ищем новый", ip)
}

func (d *dnsResolver) purgeYouTubeCache() {
	d.mu.Lock()
	for key, entry := range d.cache {
		if len(entry.resp) < 12 {
			continue
		}
		name, _, ok := decodeDNSName(entry.resp, 12)
		if ok && isYouTubeEcosystem(normalizeHostASCII(name)) {
			delete(d.cache, key)
		}
	}
	d.mu.Unlock()
	d.hostMu.Lock()
	for name := range d.hostIPs {
		if isYouTubeEcosystem(name) {
			delete(d.hostIPs, name)
		}
	}
	d.hostMu.Unlock()
}

func (e *Engine) triggerYouTubeRescue() {
	if e == nil || e.cfg == nil {
		return
	}
	if e.youtubeProxyIP().IsValid() {
		return
	}
	now := time.Now()
	e.ytMu.Lock()
	if e.ytBusy || (!e.ytLastTry.IsZero() && now.Sub(e.ytLastTry) < youtubeRescueCooldown) {
		e.ytMu.Unlock()
		return
	}
	e.ytBusy = true
	e.ytLastTry = now
	e.ytMu.Unlock()
	go func() {
		defer func() {
			e.ytMu.Lock()
			e.ytBusy = false
			e.ytMu.Unlock()
		}()
		ip := e.rescueYouTubeProxy()
		if !ip.IsValid() {
			e.logLimited("yt-rescue", "YouTube: SNI-прокси не найден")
			return
		}
		e.setYouTubeProxyIP(ip)
		e.logf("YouTube: найден рабочий SNI-прокси %s", ip)
	}()
}

func (e *Engine) rescueYouTubeProxy() netip.Addr {
	if e.dns == nil {
		return netip.Addr{}
	}
	proxies := e.dns.discoverYouTubeSNIProxies(e.ctx, 2800*time.Millisecond)
	if len(proxies) == 0 {
		return netip.Addr{}
	}
	filtered := proxies[:0]
	for _, p := range proxies {
		if e.proxyRecentlyFailed(p.IP) {
			continue
		}
		filtered = append(filtered, p)
	}
	proxies = filtered
	if len(proxies) > youtubeRescueProxies {
		proxies = proxies[:youtubeRescueProxies]
	}
	if len(proxies) == 0 {
		return netip.Addr{}
	}
	ctx, cancel := context.WithTimeout(e.ctx, youtubeRescueTimeout)
	defer cancel()
	results := make(chan netip.Addr, len(proxies))
	var wg sync.WaitGroup
	for _, p := range proxies {
		wg.Add(1)
		go func(ip netip.Addr) {
			defer wg.Done()
			if e.verifyYouTubeProxy(ctx, ip) {
				select {
				case results <- ip:
				default:
				}
			}
		}(p.IP)
	}
	go func() {
		wg.Wait()
		close(results)
	}()
	select {
	case ip, ok := <-results:
		if !ok {
			return netip.Addr{}
		}
		return ip
	case <-ctx.Done():
		return netip.Addr{}
	}
}
