package proxy

import (
	"errors"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// udpFlow is a client's packets to one destination.
type udpFlow struct {
	a      *udpAssociation
	target string
	// header starts each reply to the client.
	header   []byte
	lastUsed atomic.Int64

	mu      sync.Mutex
	tunnel  UDPTunnel
	opening bool
	closed  bool
	pending [][]byte
	// waitUntil: packets are dropped until then, after a failure.
	waitUntil time.Time
	tracked   *trackedConn
}

// send passes the client's packet on, or keeps it for a tunnel being opened.
func (f *udpFlow) send(p []byte) {
	f.lastUsed.Store(time.Now().UnixNano())
	f.mu.Lock()
	switch {
	case f.closed:
		f.mu.Unlock()
	case f.tunnel != nil:
		tunnel, tracked := f.tunnel, f.tracked
		f.mu.Unlock()
		tracked.addUp(len(p))
		if err := tunnel.WritePacket(p); err != nil {
			f.tunnelEnded(tunnel, err)
		}
	case f.opening:
		if len(f.pending) < udpPending {
			f.pending = append(f.pending, append([]byte(nil), p...))
		}
		f.mu.Unlock()
	case time.Now().Before(f.waitUntil):
		f.mu.Unlock()
	default:
		f.opening = true
		f.pending = append(f.pending[:0], append([]byte(nil), p...))
		f.mu.Unlock()
		go f.open()
	}
}

// open opens the tunnel, sends what waited, and reads the replies.
func (f *udpFlow) open() {
	a := f.a
	if allow := a.s.AllowUDP; allow != nil {
		if host, port, err := net.SplitHostPort(f.target); err != nil || !allow(host, port) {
			f.mu.Lock()
			f.opening = false
			f.pending = nil
			f.waitUntil = time.Now().Add(udpRefusedWait)
			f.mu.Unlock()
			a.s.Conns.refusedUDP(a.inbound, a.clientAddr, f.target, RoutePort)
			logx.Debug("UDP refused at once: the VPN does not carry it client=%s target=%s", a.clientAddr, logx.Target(f.target))
			return
		}
	}
	tracked := a.s.Conns.beginUDP(a.inbound, a.clientAddr, f.target)
	tunnel, err := a.opener.OpenUDP(f.target, a.clientKey)
	f.mu.Lock()
	f.opening = false
	pending := f.pending
	f.pending = nil
	if errors.Is(err, errUDPEngineStopped) {
		f.mu.Unlock()
		a.s.Conns.failed(tracked, f.target, err)
		// The client's next packet goes to a new association, on the running
		// engine.
		_ = a.conn.Close()
		return
	}
	if err != nil {
		wait := udpRetryWait
		var connectErr *proxyConnectHTTPError
		if errors.Is(err, ErrUDPPort) || errors.Is(err, ErrBlockedByRule) || (errors.As(err, &connectErr) && connectErr.statusCode == 502) {
			wait = udpRefusedWait
		}
		f.waitUntil = time.Now().Add(wait)
		f.mu.Unlock()
		a.s.Conns.failed(tracked, f.target, err)
		logx.Debug("UDP tunnel open failed client=%s target=%s err=%s", a.clientAddr, logx.Target(f.target), logx.Err(err))
		return
	}
	if f.closed {
		f.mu.Unlock()
		_ = tunnel.Close()
		a.s.Conns.end(tracked)
		return
	}
	f.tunnel, f.tracked = tunnel, tracked
	f.mu.Unlock()
	transport := ""
	if a.s.Transport != nil {
		transport = a.s.Transport()
	}
	a.s.Conns.openedUDP(tracked, tunnel, transport)
	logx.Debug("UDP tunnel opened client=%s target=%s", a.clientAddr, logx.Target(f.target))
	for _, p := range pending {
		tracked.addUp(len(p))
		if err := tunnel.WritePacket(p); err != nil {
			f.tunnelEnded(tunnel, err)
			return
		}
	}
	f.readTunnel(tunnel, tracked)
}

// readTunnel passes the replies to the client until the tunnel ends.
func (f *udpFlow) readTunnel(tunnel UDPTunnel, tracked *trackedConn) {
	a := f.a
	buf := make([]byte, len(f.header)+udpMaxPacket+1)
	copy(buf, f.header)
	for {
		n, err := tunnel.ReadPacket(buf[len(f.header):])
		if err != nil {
			f.tunnelEnded(tunnel, err)
			return
		}
		f.lastUsed.Store(time.Now().UnixNano())
		tracked.addDown(n)
		a.mu.Lock()
		peer := a.peer
		a.mu.Unlock()
		if _, err := a.sock.WriteToUDPAddrPort(buf[:len(f.header)+n], peer); err != nil && errors.Is(err, net.ErrClosed) {
			f.tunnelEnded(tunnel, err)
			return
		}
	}
}

// tunnelEnded forgets a tunnel that ended; the next packet opens a new one.
func (f *udpFlow) tunnelEnded(tunnel UDPTunnel, err error) {
	f.mu.Lock()
	if f.tunnel != tunnel {
		f.mu.Unlock()
		return
	}
	f.tunnel = nil
	tracked := f.tracked
	f.tracked = nil
	if !f.closed {
		f.waitUntil = time.Now().Add(udpRetryWait)
	}
	f.mu.Unlock()
	_ = tunnel.Close()
	f.a.s.Conns.end(tracked)
	logx.Debug("UDP tunnel ended client=%s target=%s err=%s", f.a.clientAddr, logx.Target(f.target), logx.Err(err))
}

func (f *udpFlow) close() {
	f.mu.Lock()
	f.closed = true
	tunnel := f.tunnel
	tracked := f.tracked
	f.tunnel, f.tracked = nil, nil
	f.mu.Unlock()
	if tunnel != nil {
		_ = tunnel.Close()
		f.a.s.Conns.end(tracked)
	}
}
