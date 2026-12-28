package server

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"log"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"
)

type DTLSListener struct {
	conn  *net.UDPConn
	store *Store
	wg    *wgServer
	dns   []string
	mtu   int
	mu    sync.Mutex
	peers map[string]*dtlsPeerConn
	seq   int
}

func ListenDTLS(addr string, store *Store, wg *wgServer, dns []string, mtu int) (*DTLSListener, error) {
	uaddr, err := net.ResolveUDPAddr("udp", addr)
	if err != nil {
		return nil, err
	}
	conn, err := net.ListenUDP("udp", uaddr)
	if err != nil {
		return nil, err
	}
	if mtu <= 0 {
		mtu = 1280
	}
	return &DTLSListener{conn: conn, store: store, wg: wg, dns: dns, mtu: mtu, peers: map[string]*dtlsPeerConn{}}, nil
}

func (l *DTLSListener) Addr() net.Addr { return l.conn.LocalAddr() }

func (l *DTLSListener) Run(ctx context.Context) error {
	done := make(chan struct{})
	defer close(done)
	go func() {
		select {
		case <-ctx.Done():
			l.conn.Close()
		case <-done:
		}
	}()
	buf := make([]byte, 64*1024)
	for {
		n, addr, err := l.conn.ReadFromUDP(buf)
		if err != nil {
			return err
		}
		if n == 0 {
			continue
		}
		pkt := append([]byte(nil), buf[:n]...)
		key := addr.String()
		l.mu.Lock()
		p := l.peers[key]
		if p == nil {
			p = &dtlsPeerConn{l: l, addr: addr, in: make(chan []byte, 256), closed: make(chan struct{})}
			l.peers[key] = p
			l.seq++
			go l.servePeer(ctx, p, l.seq)
		}
		l.mu.Unlock()
		select {
		case p.in <- pkt:
		default:
		}
	}
}

func (l *DTLSListener) removePeer(p *dtlsPeerConn) {
	l.mu.Lock()
	if l.peers[p.addr.String()] == p {
		delete(l.peers, p.addr.String())
	}
	l.mu.Unlock()
}

func (l *DTLSListener) servePeer(ctx context.Context, p *dtlsPeerConn, id int) {
	defer l.removePeer(p)
	cert, err := selfsign.GenerateSelfSigned()
	if err != nil {
		log.Printf("dtls cert: %v", err)
		return
	}
	dc, err := dtls.Server(p, p.addr, &dtls.Config{
		Certificates:          []tls.Certificate{cert},
		ExtendedMasterSecret:  dtls.RequireExtendedMasterSecret,
		CipherSuites:          []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
		ConnectionIDGenerator: dtls.OnlySendCIDGenerator(),
		MTU:                   1100,
		FlightInterval:        500 * time.Millisecond,
	})
	if err != nil {
		return
	}
	defer dc.Close()

	_ = dc.SetReadDeadline(time.Now().Add(45 * time.Second))
	buf := make([]byte, 8192)
	n, err := dc.Read(buf)
	if err != nil {
		return
	}
	_ = dc.SetReadDeadline(time.Time{})
	msg := string(buf[:n])
	deviceID, password, ok := parseDTLSAuth(msg)
	if !ok {
		_, _ = dc.Write([]byte("DENIED:bad_auth"))
		return
	}
	acc, _, err := l.store.Authenticate(password, deviceID)
	if err != nil {
		_, _ = dc.Write([]byte("DENIED:" + dtlsReason(err)))
		return
	}
	if !AccessAllows(acc, config.ProtocolQWDTT, config.MethodDTLS) {
		_, _ = dc.Write([]byte("DENIED:protocol"))
		return
	}
	if _, err = l.store.AssignDevice(acc, deviceID, ""); err != nil {
		_, _ = dc.Write([]byte("DENIED:" + dtlsReason(err)))
		return
	}
	if strings.HasPrefix(msg, "GETCONF:") {
		if l.wg == nil {
			_, _ = dc.Write([]byte("NOCONF"))
			return
		}
		ini, err := l.wg.ConfigurePeer(deviceID, strings.Join(l.dns, ", "))
		if err != nil {
			log.Printf("dtls wg config: %v", err)
			_, _ = dc.Write([]byte("NOCONF"))
			return
		}
		if _, err := dc.Write([]byte(ini)); err != nil {
			return
		}
	} else {
		if _, err := dc.Write([]byte("OK")); err != nil {
			return
		}
	}
	l.pumpWG(ctx, dc, fmt.Sprintf("%d-%d", id, time.Now().UnixNano()))
}

func (l *DTLSListener) pumpWG(ctx context.Context, dc net.Conn, id string) {
	ep := l.wg.Attach(dc, id)
	buf := make([]byte, 64*1024)
	for {
		_ = dc.SetReadDeadline(time.Now().Add(60 * time.Second))
		n, err := dc.Read(buf)
		if err != nil {
			return
		}
		if n == 0 {
			continue
		}
		pkt := append([]byte(nil), buf[:n]...)
		if pkt[0] == 0xFF {
			_, _ = dc.Write([]byte{0xFF})
			continue
		}
		l.wg.bind.deliver(pkt, ep)
	}
}

type dtlsPeerConn struct {
	l      *DTLSListener
	addr   *net.UDPAddr
	in     chan []byte
	closed chan struct{}
	rdl    time.Time
	mu     sync.Mutex
}

func (p *dtlsPeerConn) ReadFrom(b []byte) (int, net.Addr, error) {
	p.mu.Lock()
	dl := p.rdl
	p.mu.Unlock()
	var timer <-chan time.Time
	if !dl.IsZero() {
		t := time.NewTimer(time.Until(dl))
		defer t.Stop()
		timer = t.C
	}
	select {
	case pkt := <-p.in:
		return copy(b, pkt), p.addr, nil
	case <-p.closed:
		return 0, nil, net.ErrClosed
	case <-timer:
		return 0, nil, errors.New("dtls: read timeout")
	}
}

func (p *dtlsPeerConn) WriteTo(b []byte, addr net.Addr) (int, error) {
	uaddr, ok := addr.(*net.UDPAddr)
	if !ok {
		return 0, errors.New("dtls: bad addr")
	}
	return p.l.conn.WriteToUDP(b, uaddr)
}

func (p *dtlsPeerConn) Close() error {
	select {
	case <-p.closed:
	default:
		close(p.closed)
	}
	return nil
}

func (p *dtlsPeerConn) LocalAddr() net.Addr  { return p.l.conn.LocalAddr() }
func (p *dtlsPeerConn) RemoteAddr() net.Addr { return p.addr }

func (p *dtlsPeerConn) SetDeadline(t time.Time) error {
	p.SetReadDeadline(t)
	return nil
}

func (p *dtlsPeerConn) SetReadDeadline(t time.Time) error {
	p.mu.Lock()
	p.rdl = t
	p.mu.Unlock()
	return nil
}

func (p *dtlsPeerConn) SetWriteDeadline(time.Time) error { return nil }

func dtlsReason(err error) string {
	msg := err.Error()
	switch {
	case strings.Contains(msg, "password"):
		return "wrong_password"
	case strings.Contains(msg, "expired"):
		return "expired"
	case strings.Contains(msg, "device"):
		return "device_mismatch"
	default:
		return "denied"
	}
}

func parseDTLSAuth(msg string) (deviceID, password string, ok bool) {
	var rest string
	switch {
	case strings.HasPrefix(msg, "GETCONF:"):
		rest = strings.TrimPrefix(msg, "GETCONF:")
		parts := strings.SplitN(rest, "|", 3)
		if len(parts) != 3 {
			return "", "", false
		}
		return parts[1], parts[2], true
	case strings.HasPrefix(msg, "AUTH:"):
		rest = strings.TrimPrefix(msg, "AUTH:")
		parts := strings.SplitN(rest, "|", 2)
		if len(parts) != 2 {
			return "", "", false
		}
		return parts[0], parts[1], true
	default:
		return "", "", false
	}
}
