package baseengine

import (
	"bytes"
	"context"
	"errors"
	"net"
	"net/netip"
	"strconv"
	"syscall"
	"time"

	"golang.org/x/sys/unix"
)

type targetAddr struct {
	Host       string
	IP         netip.Addr
	Port       int
	VirtualDNS bool
}

func (t targetAddr) dialHost() string {
	if t.Host != "" {
		return t.Host
	}
	if t.IP.IsValid() {
		return t.IP.Unmap().String()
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
	if e.cfg.TimeoutMS > 0 {
		if raw, err := tcp.SyscallConn(); err == nil {
			_ = raw.Control(func(fd uintptr) {
				_ = unix.SetsockoptInt(int(fd), unix.IPPROTO_TCP, unix.TCP_USER_TIMEOUT, e.cfg.TimeoutMS)
			})
		}
	}
	applyPostConnectTuning(tcp, g, port)
	return tcp, nil
}

func readInitial(conn net.Conn, max int) ([]byte, bool, error) {
	if max < 4096 {
		max = 4096
	}
	buf := make([]byte, max)
	_ = conn.SetReadDeadline(time.Now().Add(800 * time.Millisecond))
	n, err := conn.Read(buf)
	if n == 0 {
		_ = conn.SetReadDeadline(time.Time{})
		if err != nil {
			var ne net.Error
			if errors.As(err, &ne) && ne.Timeout() {
				return nil, false, nil
			}
			return nil, false, err
		}
		return nil, false, nil
	}
	for n < max {
		need := 0
		if n < 6 && buf[0] == 0x16 && (n < 2 || buf[1] == 0x03) {
			need = 6
		} else if isTLSClientHello(buf[:n]) {
			recLen := int(tlsU16(buf[:n], 3))
			total := recLen + 5
			if total > n && total <= max {
				need = total
			}
		} else if isHTTPRequest(buf[:n]) {
			if !bytes.Contains(buf[:n], []byte("\r\n\r\n")) && !bytes.Contains(buf[:n], []byte("\n\n")) {
				need = n + 1
			}
		}
		if need <= n {
			break
		}
		_ = conn.SetReadDeadline(time.Now().Add(120 * time.Millisecond))
		m, rerr := conn.Read(buf[n:])
		if m > 0 {
			n += m
		}
		if rerr != nil {
			break
		}
		if m == 0 {
			break
		}
	}
	_ = conn.SetReadDeadline(time.Time{})
	return buf[:n], true, nil
}

func (e *Engine) proxyConn(client net.Conn, target targetAddr) {
	if !e.acquire() {
		_ = client.Close()
		return
	}
	defer e.release()
	if target.VirtualDNS && target.Port == 53 {
		e.proxyDNSTCP(client)
		return
	}
	e.stats.tcpConn()
	initial, hasData, err := readInitial(client, e.cfg.BufSize)
	if err != nil {
		_ = client.Close()
		return
	}
	if !hasData {
		remote, derr := e.dialTCP(nil, nil, target)
		if derr != nil {
			_ = client.Close()
			return
		}
		e.relay(client, remote, nil, nil)
		return
	}
	var info ProtoInfo
	analyze(initial, &info)
	host := normalizeHost(extractHost(initial))
	if host == "" {
		host = normalizeHost(target.Host)
	}
	if e.warp != nil {
		decision := e.warp.routeFor(target, host)
		if decision == routeBypass {
			e.relayPlain(client, target, initial)
			return
		}
		if decision == routeWarp {
			if host != "" && e.warp.routeHost(host) == routeWarp {
				e.warp.rememberWarpIP(target.effectiveIP())
			}
			if e.tryWarpTCP(client, target, initial) {
				return
			}
		}
	}
	tried := make(map[int]bool)
	failure := 0
	usedDirect := false
	for {
		g := e.selectTCPGroup(target.effectiveIP(), target.Port, initial, host, tried, failure)
		if g == nil {
			if usedDirect {
				_ = client.Close()
				return
			}
			usedDirect = true
			remote, derr := e.dialTCP(nil, nil, target)
			if derr != nil {
				_ = client.Close()
				return
			}
			if werr := writeRaw(remote, initial); werr != nil {
				_ = remote.Close()
				_ = client.Close()
				return
			}
			e.relay(client, remote, nil, nil)
			return
		}
		if g.RST {
			_ = client.Close()
			return
		}
		tried[g.ID] = true
		e.stats.groupCall(g.ID)
		remote, derr := e.dialTCP(nil, g, target)
		if derr != nil {
			e.stats.groupFail(g.ID)
			failure = DetectConn
			continue
		}
		var attemptInfo ProtoInfo
		if serr := e.sendInitial(remote, initial, g, &attemptInfo, target.effectiveIP()); serr != nil {
			_ = remote.Close()
			e.stats.groupFail(g.ID)
			failure = DetectConn
			continue
		}
		var prefix []byte
		validate := e.hasCascade(target.effectiveIP(), target.Port, initial, host, g.ID)
		if validate {
			var detect int
			prefix, detect, _ = e.readServerPrefix(remote, initial, g)
			if detect != 0 {
				_ = remote.Close()
				e.stats.groupFail(g.ID)
				failure = detect
				continue
			}
		}
		e.hostCachePut(host, g.ID)
		e.relay(client, remote, prefix, g)
		return
	}
}
