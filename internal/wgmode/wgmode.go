package wgmode

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"

	"github.com/framecraft/framecraft/internal/carrier"
)

const LocalPort = "9000"

func dtlsConfig(cert tls.Certificate) *dtls.Config {
	return &dtls.Config{
		Certificates:          []tls.Certificate{cert},
		InsecureSkipVerify:    true,
		ExtendedMasterSecret:  dtls.RequireExtendedMasterSecret,
		CipherSuites:          []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
		ConnectionIDGenerator: dtls.OnlySendCIDGenerator(),
		MTU:                   1100,
		FlightInterval:        500 * time.Millisecond,
	}
}

type chanConn struct {
	ch       carrier.Channel
	rdl      atomic.Int64
	wmu      chan struct{}
	closed   chan struct{}
	closedFn func()
	fakeAddr *net.UDPAddr
	sent     atomic.Uint64
	recv     atomic.Uint64
}

func newChanConn(ch carrier.Channel) *chanConn {
	return &chanConn{ch: ch, wmu: make(chan struct{}, 1), closed: make(chan struct{}), fakeAddr: &net.UDPAddr{}}
}

func randIntn(n int) int {
	if n <= 0 {
		return 0
	}
	var b [1]byte
	if _, err := rand.Read(b[:]); err != nil {
		return 0
	}
	return int(b[0]) % (n + 1)
}

func randRead(b []byte) { _, _ = rand.Read(b) }

func (c *chanConn) Read(b []byte) (int, error) {
	var ctx context.Context = context.Background()
	if dl := c.rdl.Load(); dl != 0 {
		var cancel context.CancelFunc
		ctx, cancel = context.WithDeadline(ctx, time.Unix(0, dl))
		defer cancel()
	}
	select {
	case <-c.closed:
		return 0, net.ErrClosed
	default:
	}
	p, err := c.ch.Recv(ctx)
	if err != nil {
		return 0, err
	}
	c.recv.Add(uint64(len(p)))
	return copy(b, p), nil
}

func (c *chanConn) Write(b []byte) (int, error) {
	select {
	case c.wmu <- struct{}{}:
		defer func() { <-c.wmu }()
	case <-c.closed:
		return 0, net.ErrClosed
	}
	ctx := context.Background()
	if dl := c.rdl.Load(); dl != 0 {
		var cancel context.CancelFunc
		ctx, cancel = context.WithDeadline(ctx, time.Unix(0, dl))
		defer cancel()
	}
	if err := c.ch.Send(ctx, append([]byte(nil), b...)); err != nil {
		return 0, err
	}
	c.sent.Add(uint64(len(b)))
	return len(b), nil
}

func (c *chanConn) Close() error {
	select {
	case <-c.closed:
	default:
		close(c.closed)
	}
	if c.closedFn != nil {
		c.closedFn()
	}
	return nil
}

func (c *chanConn) LocalAddr() net.Addr  { return c.fakeAddr }
func (c *chanConn) RemoteAddr() net.Addr { return c.fakeAddr }

func (c *chanConn) ReadFrom(b []byte) (int, net.Addr, error) {
	n, err := c.Read(b)
	return n, c.fakeAddr, err
}

func (c *chanConn) WriteTo(b []byte, _ net.Addr) (int, error) {
	n, err := c.Write(b)
	return n, err
}
func (c *chanConn) SetDeadline(t time.Time) error {
	c.SetReadDeadline(t)
	c.SetWriteDeadline(t)
	return nil
}
func (c *chanConn) SetReadDeadline(t time.Time) error  { c.rdl.Store(deadlineUnix(t)); return nil }
func (c *chanConn) SetWriteDeadline(t time.Time) error { return nil }

func deadlineUnix(t time.Time) int64 {
	if t.IsZero() {
		return 0
	}
	return t.UnixNano()
}

func dialDTLS(ctx context.Context, ch carrier.Channel) (net.Conn, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	cc := newChanConn(ch)
	dl, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	cert, err := selfsign.GenerateSelfSigned()
	if err != nil {
		return nil, fmt.Errorf("wgmode: cert: %w", err)
	}
	type res struct {
		c   *dtls.Conn
		err error
	}
	chres := make(chan res, 1)
	go func() {
		c, err := dtls.Client(cc, cc.RemoteAddr(), dtlsConfig(cert))
		chres <- res{c, err}
	}()
	tick := time.NewTicker(5 * time.Second)
	defer tick.Stop()
	for {
		select {
		case r := <-chres:
			if r.err != nil {
				return nil, fmt.Errorf("wgmode: dtls: %w", r.err)
			}
			return r.c, nil
		case <-tick.C:
			fmt.Printf("STAGE|dtls|handshake sent=%d recv=%d\n", cc.sent.Load(), cc.recv.Load())
		case <-dl.Done():
			cc.Close()
			return nil, fmt.Errorf("wgmode: dtls timeout sent=%d recv=%d: %w", cc.sent.Load(), cc.recv.Load(), dl.Err())
		}
	}
}

type tunnelConn struct {
	net.Conn
	ch   carrier.Channel
	once sync.Once
}

func (t *tunnelConn) Close() error {
	t.once.Do(func() { _ = t.ch.Close() })
	return t.Conn.Close()
}

func FetchConfig(ctx context.Context, ch carrier.Channel, deviceID, password string) (string, net.Conn, error) {
	dc, err := dialDTLS(ctx, ch)
	if err != nil {
		return "", nil, err
	}
	conn := &tunnelConn{Conn: dc, ch: ch}
	payload := fmt.Sprintf("GETCONF:%s|%s|%s", LocalPort, deviceID, password)
	_ = dc.SetWriteDeadline(time.Now().Add(15 * time.Second))
	if _, err := dc.Write([]byte(payload)); err != nil {
		conn.Close()
		return "", nil, fmt.Errorf("wgmode: getconf write: %w", err)
	}
	buf := make([]byte, 8192)
	_ = dc.SetReadDeadline(time.Now().Add(45 * time.Second))
	n, err := dc.Read(buf)
	_ = dc.SetReadDeadline(time.Time{})
	if err != nil {
		conn.Close()
		return "", nil, fmt.Errorf("wgmode: getconf read: %w", err)
	}
	resp := string(buf[:n])
	switch {
	case resp == "NOCONF":
		conn.Close()
		return "", nil, errors.New("wgmode: server has no config yet (NOCONF)")
	case strings.HasPrefix(resp, "DENIED:"):
		conn.Close()
		return "", nil, fmt.Errorf("wgmode: %s", denReason(resp))
	case strings.Contains(resp, "[Interface]") && strings.Contains(resp, "PrivateKey"):
		return resp, conn, nil
	default:
		conn.Close()
		return "", nil, fmt.Errorf("wgmode: unexpected reply: %q", clip(resp, 120))
	}
}

func AuthOnly(ctx context.Context, ch carrier.Channel, deviceID, password string) (net.Conn, error) {
	dc, err := dialDTLS(ctx, ch)
	if err != nil {
		return nil, err
	}
	conn := &tunnelConn{Conn: dc, ch: ch}
	_ = dc.SetWriteDeadline(time.Now().Add(15 * time.Second))
	if _, err := dc.Write([]byte(fmt.Sprintf("AUTH:%s|%s", deviceID, password))); err != nil {
		conn.Close()
		return nil, fmt.Errorf("wgmode: auth write: %w", err)
	}
	return conn, nil
}

func denReason(resp string) string {
	reason := strings.TrimPrefix(resp, "DENIED:")
	switch reason {
	case "wrong_password":
		return "FATAL_AUTH: неверный пароль подключения"
	case "expired":
		return "FATAL_AUTH: срок действия пароля истёк"
	case "device_mismatch":
		return "FATAL_AUTH: пароль привязан к другому устройству"
	default:
		return "FATAL_AUTH: подключение отклонено (" + reason + ")"
	}
}
