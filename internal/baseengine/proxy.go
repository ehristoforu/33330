package baseengine

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"strconv"
	"syscall"
	"time"
)

type targetAddr struct {
	Host       string
	IP         netip.Addr
	Port       int
	VirtualDNS bool
}

func (t targetAddr) dialHost() string {
	if t.IP.IsValid() {
		return t.IP.Unmap().String()
	}
	if t.Host != "" {
		return t.Host
	}
	return ""
}

func (t targetAddr) effectiveIP() netip.Addr {
	if t.IP.IsValid() {
		return t.IP.Unmap()
	}
	if addr, err := netip.ParseAddr(t.Host); err == nil {
		return addr.Unmap()
	}
	return netip.Addr{}
}

func (e *Engine) dialTCP(parent context.Context, g *Group, target targetAddr) (*net.TCPConn, error) {
	host := target.dialHost()
	if host == "" {
		return nil, errors.New("empty target host")
	}
	if !e.cfg.Resolve {
		if _, err := netip.ParseAddr(host); err != nil {
			return nil, errors.New("domain resolve disabled")
		}
	}
	ctx, cancel := context.WithTimeout(e.ctx, 12*time.Second)
	defer cancel()
	if parent != nil {
		go func() {
			select {
			case <-parent.Done():
				cancel()
			case <-ctx.Done():
			}
		}()
	}
	port := target.Port
	if port <= 0 || port > 65535 {
		return nil, errors.New("invalid port")
	}
	ipKey := target.effectiveIP()
	dialer := net.Dialer{
		Timeout:   10 * time.Second,
		KeepAlive: 30 * time.Second,
	}
	if e.cfg.BindIP != "" {
		if ip := net.ParseIP(e.cfg.BindIP); ip != nil {
			dialer.LocalAddr = &net.TCPAddr{IP: ip}
		}
	}
	if g != nil {
		dialer.Control = func(network, address string, c syscall.RawConn) error {
			var ctlErr error
			if err := c.Control(func(fd uintptr) {
				configureSocket(int(fd), g)
			}); err != nil {
				ctlErr = err
			}
			return ctlErr
		}
	}
	conn, err := dialer.DialContext(ctx, "tcp", net.JoinHostPort(host, strconv.Itoa(port)))
	if err != nil {
		var ne net.Error
		if g != nil && e.deadIPs != nil && errors.As(err, &ne) && ne.Timeout() {
			if e.deadIPs.noteSynTimeout(ipKey, time.Now()) {
				e.logLimited("deadip", "Маршрут: IP %s в карантине после SYN-таймаутов", ipKey)
			}
		}
		return nil, err
	}
	tcp, ok := conn.(*net.TCPConn)
	if !ok {
		_ = conn.Close()
		return nil, errors.New("unexpected tcp conn type")
	}
	_ = tcp.SetNoDelay(true)
	_ = tcp.SetKeepAlive(true)
	_ = tcp.SetKeepAlivePeriod(30 * time.Second)
	applyPostConnectTuning(tcp, g, port)
	if g != nil && e.deadIPs != nil {
		e.deadIPs.markOK(ipKey, time.Now())
	}
	return tcp, nil
}
