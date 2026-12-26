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

var (
	rescueFallbackOnce sync.Once
	rescueFallbackGrp  *Group
)

func rescueFallbackGroup() *Group {
	rescueFallbackOnce.Do(func() {
		cfg, err := ParseConfig([]string{"-Kt", "-V443", "-r1+s", "-r1+sm", "-s0+s", "-s0+sm", "-s0+se", "-At,r,s"})
		if err == nil && len(cfg.Groups) > 0 {
			rescueFallbackGrp = cfg.Groups[0]
		}
	})
	return rescueFallbackGrp
}

func (e *Engine) selectRescueGroups(host string) []*Group {
	var primary, secondary []*Group
	for _, g := range e.cfg.Groups {
		if g == nil || g.RST || g.DropQuic || g.HRR {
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
		if g.Detect == 0 {
			primary = append(primary, g)
		} else {
			secondary = append(secondary, g)
		}
	}
	out := append(primary, secondary...)
	if len(out) > 3 {
		out = out[:3]
	}
	if len(out) == 0 {
		if g := rescueFallbackGroup(); g != nil {
			out = append(out, g)
		}
	}
	return out
}

func (e *Engine) verifyYouTubeProxy(parent context.Context, ip netip.Addr) bool {
	groups := e.selectRescueGroups("www.youtube.com")
	if len(groups) == 0 {
		return false
	}
	ctx, cancel := context.WithTimeout(parent, 4500*time.Millisecond)
	defer cancel()
	results := make(chan bool, len(groups))
	for _, g := range groups {
		go func(group *Group) {
			results <- e.verifyYouTubeProxyGroup(ctx, ip, group)
		}(g)
	}
	for i := 0; i < len(groups); i++ {
		select {
		case ok := <-results:
			if ok {
				cancel()
				return true
			}
		case <-ctx.Done():
			return false
		}
	}
	return false
}

func (e *Engine) verifyYouTubeProxyGroup(ctx context.Context, ip netip.Addr, group *Group) bool {
	const host = "www.youtube.com"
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
	if err := c.e.sendInitial(tcp, p, c.g, &info, c.dst); err != nil {
		return 0, err
	}
	return len(p), nil
}
