package baseengine

import (
	"context"
	"crypto/tls"
	"errors"
	"io"
	"net"
	"net/netip"
	"sync"
	"time"
)

const (
	youtubeRescueCooldown = 60 * time.Second
	youtubeRescueTimeout  = 5200 * time.Millisecond
	youtubeRescueMinBytes = 24 * 1024
	youtubeRescueProxies  = 3
)

func (e *Engine) youtubeProxyIP() netip.Addr {
	if e == nil {
		return netip.Addr{}
	}
	if p := e.ytProxy.Load(); p != nil && p.IsValid() {
		return p.Unmap()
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
	if e.dns != nil {
		e.dns.purgeYouTubeCache()
	}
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
	if len(proxies) > youtubeRescueProxies {
		proxies = proxies[:youtubeRescueProxies]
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

func (e *Engine) selectRescueGroup(host string) *Group {
	for _, g := range e.cfg.Groups {
		if g == nil || g.Detect != 0 || g.RST || g.DropQuic || g.HostFakeSplit || g.HRR {
			continue
		}
		if g.Proto&ProtoUDP != 0 {
			continue
		}
		if !groupMatchesPort(g, 443) {
			continue
		}
		if len(g.Hosts) > 0 && !hostMatches(g.Hosts, host) {
			continue
		}
		if g.Proto&^(ProtoIPv4|ProtoTCP|ProtoHTTP|ProtoHTTPS|ProtoQUIC|ProtoDiscord) != 0 {
			continue
		}
		check := g.Proto &^ (ProtoIPv4 | ProtoTCP)
		if check != 0 && check&ProtoHTTPS == 0 {
			continue
		}
		return g
	}
	return nil
}

func (e *Engine) verifyYouTubeProxy(parent context.Context, ip netip.Addr) bool {
	const host = "www.youtube.com"
	ctx, cancel := context.WithTimeout(parent, 4500*time.Millisecond)
	defer cancel()
	dialer := net.Dialer{Timeout: 2500 * time.Millisecond}
	raw, err := dialer.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), "443"))
	if err != nil {
		return false
	}
	defer raw.Close()
	tcp, ok := raw.(*net.TCPConn)
	if !ok {
		return false
	}
	_ = tcp.SetNoDelay(true)
	group := e.selectRescueGroup(host)
	desync := &desyncConn{Conn: tcp, e: e, g: group, dst: ip}
	tlsConn := tls.Client(desync, &tls.Config{
		ServerName:         host,
		InsecureSkipVerify: true,
		MinVersion:         tls.VersionTLS12,
	})
	defer tlsConn.Close()
	if deadline, ok := ctx.Deadline(); ok {
		_ = tlsConn.SetDeadline(deadline)
	}
	if err := tlsConn.HandshakeContext(ctx); err != nil {
		return false
	}
	req := "GET / HTTP/1.1\r\nHost: www.youtube.com\r\nUser-Agent: Mozilla/5.0\r\nAccept: text/html\r\nConnection: close\r\n\r\n"
	if _, err := io.WriteString(tlsConn, req); err != nil {
		return false
	}
	buf := make([]byte, 8192)
	total := 0
	for total < youtubeRescueMinBytes {
		n, rerr := tlsConn.Read(buf)
		if n > 0 {
			total += n
		}
		if rerr != nil {
			return total >= youtubeRescueMinBytes && !errors.Is(rerr, context.DeadlineExceeded)
		}
	}
	return true
}

type desyncConn struct {
	net.Conn
	e     *Engine
	g     *Group
	dst   netip.Addr
	mu    sync.Mutex
	first bool
}

func (c *desyncConn) Write(p []byte) (int, error) {
	c.mu.Lock()
	first := !c.first
	c.first = true
	c.mu.Unlock()
	if !first || c.g == nil || !isTLSClientHello(p) {
		return c.Conn.Write(p)
	}
	tcp, ok := c.Conn.(*net.TCPConn)
	if !ok {
		return c.Conn.Write(p)
	}
	var info ProtoInfo
	info.Init = false
	buf := applyTransforms(p, c.g, &info)
	if g := c.g; g.WSSize || g.Rcvbuf > 0 || g.DropSack {
		applyPostConnectTuning(tcp, g, 443)
	}
	actions := buildWireActions(buf, c.g, &info)
	if err := c.e.sendWireActions(tcp, buf, &info, c.g, c.dst, actions); err != nil {
		return 0, err
	}
	return len(p), nil
}
