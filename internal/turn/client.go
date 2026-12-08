// Package turn wraps pion/turn (the same battle-tested client used by qWDTT)
// behind Unitt's small carrier interface.
package turn

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
	"sync/atomic"
	"time"

	"github.com/pion/logging"
	"github.com/pion/transport/v5/stdnet"
	pturn "github.com/pion/turn/v5"
)

type Credentials struct {
	Username string
	Password string
	URLs     []string
	Realm    string
	Nonce    string
}

type Options struct {
	Transport string // udp|tcp|tls
	FrontSNI  string
	Timeout   time.Duration
}

type nullLoggerFactory struct{}

func (n *nullLoggerFactory) NewLogger(scope string) logging.LeveledLogger {
	return &logLogger{prefix: scope}
}

// Debug включает подробный лог pion/turn: видно, доходят ли данные пира
// и какие ошибки глотает клиент.
var Debug atomic.Bool

type logLogger struct{ prefix string }

func (l *logLogger) Trace(msg string)                  {}
func (l *logLogger) Tracef(string, ...interface{})     {}
func (l *logLogger) Debug(msg string)                  { l.print(msg) }
func (l *logLogger) Debugf(f string, a ...interface{}) { l.print(fmt.Sprintf(f, a...)) }
func (l *logLogger) Info(msg string)                   { l.print(msg) }
func (l *logLogger) Infof(f string, a ...interface{})  { l.print(fmt.Sprintf(f, a...)) }
func (l *logLogger) Warn(msg string)                   { l.print(msg) }
func (l *logLogger) Warnf(f string, a ...interface{})  { l.print(fmt.Sprintf(f, a...)) }
func (l *logLogger) Error(msg string)                  { l.print(msg) }
func (l *logLogger) Errorf(f string, a ...interface{}) { l.print(fmt.Sprintf(f, a...)) }
func (l *logLogger) print(msg string) {
	if Debug.Load() || l.prefix == "warn" || l.prefix == "error" {
		fmt.Printf("TURN|%s|%s\n", l.prefix, msg)
	}
}

type nullLogger struct{}

func (n *nullLogger) Trace(_ string)                    {}
func (n *nullLogger) Tracef(_ string, _ ...interface{}) {}
func (n *nullLogger) Debug(_ string)                    {}
func (n *nullLogger) Debugf(_ string, _ ...interface{}) {}
func (n *nullLogger) Info(_ string)                     {}
func (n *nullLogger) Infof(_ string, _ ...interface{})  {}
func (n *nullLogger) Warn(_ string)                     {}
func (n *nullLogger) Warnf(_ string, _ ...interface{})  {}
func (n *nullLogger) Error(_ string)                    {}
func (n *nullLogger) Errorf(_ string, _ ...interface{}) {}

type Client struct {
	tc       *pturn.Client
	relay    net.PacketConn
	turnAddr string
}

type connectedUDPConn struct{ *net.UDPConn }

func (c *connectedUDPConn) WriteTo(p []byte, _ net.Addr) (int, error) { return c.Write(p) }

// Dial connects to the first usable TURN URL.
func Dial(ctx context.Context, creds Credentials, opt Options) (*Client, error) {
	if len(creds.URLs) == 0 {
		return nil, errors.New("turn: no urls")
	}
	if opt.Timeout == 0 {
		opt.Timeout = 10 * time.Second
	}
	var lastErr error
	for _, raw := range creds.URLs {
		c, err := dialOne(ctx, creds, raw, opt)
		if err != nil {
			lastErr = err
			continue
		}
		return c, nil
	}
	if lastErr == nil {
		lastErr = errors.New("turn: no reachable url")
	}
	return nil, lastErr
}

func dialOne(ctx context.Context, creds Credentials, raw string, opt Options) (*Client, error) {
	host, tr, useTLS, err := splitTarget(raw, opt.Transport)
	if err != nil {
		return nil, err
	}
	d := net.Dialer{Timeout: opt.Timeout}
	var pktConn net.PacketConn
	var closer net.Conn
	switch {
	case useTLS:
		rawConn, err := d.DialContext(ctx, "tcp", host)
		if err != nil {
			return nil, err
		}
		h, _, _ := net.SplitHostPort(host)
		tc := tls.Client(rawConn, &tls.Config{ServerName: h, MinVersion: tls.VersionTLS12})
		if err := tc.HandshakeContext(ctx); err != nil {
			rawConn.Close()
			return nil, err
		}
		pktConn = pturn.NewSTUNConn(tc)
		closer = tc
	case tr == "tcp":
		rawConn, err := d.DialContext(ctx, "tcp", host)
		if err != nil {
			return nil, err
		}
		pktConn = pturn.NewSTUNConn(rawConn)
		closer = rawConn
	default:
		raddr, err := net.ResolveUDPAddr("udp", host)
		if err != nil {
			return nil, fmt.Errorf("turn: resolve %s: %w", host, err)
		}
		c, err := net.DialUDP("udp", nil, raddr)
		if err != nil {
			return nil, err
		}
		_ = c.SetReadBuffer(625 * 1024)
		_ = c.SetWriteBuffer(625 * 1024)
		pktConn = &connectedUDPConn{c}
		closer = c
	}

	family := pturn.RequestedAddressFamilyIPv4
	tc, err := pturn.NewClient(&pturn.ClientConfig{
		STUNServerAddr:         host,
		TURNServerAddr:         host,
		Conn:                   pktConn,
		Username:               creds.Username,
		Password:               creds.Password,
		Realm:                  creds.Realm,
		RequestedAddressFamily: family,
		LoggerFactory:          &nullLoggerFactory{},
		// Как в qWDTT: дефолтный Net перечисляет интерфейсы через
		// NETLINK_ROUTE — на части прошивок это denied для приложений.
		// Нулевой stdnet.Net умеет всё нужное UDP-клиенту без перечисления.
		Net: new(stdnet.Net),
	})
	if err != nil {
		closer.Close()
		return nil, err
	}
	listenCtx, cancel := context.WithTimeout(ctx, opt.Timeout)
	defer cancel()
	_ = listenCtx
	if err := tc.Listen(); err != nil {
		tc.Close()
		closer.Close()
		return nil, err
	}
	return &Client{tc: tc, turnAddr: host}, nil
}

// Allocate asks for a relay address.
func (c *Client) Allocate(ctx context.Context) error {
	if ctx == nil {
		ctx = context.Background()
	}
	type res struct {
		relay net.PacketConn
		err   error
	}
	ch := make(chan res, 1)
	go func() {
		r, err := c.tc.Allocate()
		ch <- res{r, err}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			return fmt.Errorf("turn: allocate: %w", r.err)
		}
		c.relay = r.relay
		return nil
	case <-ctx.Done():
		return fmt.Errorf("turn: allocate: %w", ctx.Err())
	case <-time.After(25 * time.Second):
		return errors.New("turn: allocate: timeout")
	}
}

func (c *Client) RelayAddr() *net.UDPAddr {
	if c.relay == nil {
		return nil
	}
	if a, ok := c.relay.LocalAddr().(*net.UDPAddr); ok {
		return a
	}
	return nil
}

func (c *Client) MappedAddr() *net.UDPAddr { return nil }

func (c *Client) CreatePermission(ctx context.Context, peer *net.UDPAddr) error {
	return c.Bind(ctx, peer)
}

func (c *Client) Bind(ctx context.Context, peer *net.UDPAddr) error {
	if c.relay == nil {
		return errors.New("turn: not allocated")
	}
	// pion создаёт permission и сам при первом WriteTo; явный вызов —
	// для строгих relay. Allocation и permissions pion обновляет сам.
	if ctx == nil {
		ctx = context.Background()
	}
	done := make(chan error, 1)
	go func() { done <- c.tc.CreatePermission(peer) }()
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(15 * time.Second):
		return errors.New("turn: permission timeout")
	}
}

func (c *Client) WriteTo(p []byte, peer *net.UDPAddr) error {
	if len(p) > 65531 {
		return errors.New("turn: payload too large")
	}
	if c.relay == nil {
		return errors.New("turn: not allocated")
	}
	_, err := c.relay.WriteTo(p, peer)
	return err
}

func (c *Client) ReadPacket(ctx context.Context) ([]byte, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	if c.relay == nil {
		return nil, errors.New("turn: not allocated")
	}
	type res struct {
		n   int
		err error
		buf []byte
	}
	// Дедлайн на сокет, иначе горутина ReadFrom переживает ctx и потом
	// съедает чужую датаграмму: сначала handshake, потом весь поток.
	if dl, ok := ctx.Deadline(); ok {
		_ = c.relay.SetReadDeadline(dl)
	} else {
		_ = c.relay.SetReadDeadline(time.Time{})
	}
	ch := make(chan res, 1)
	go func() {
		buf := make([]byte, 65536)
		n, _, err := c.relay.ReadFrom(buf)
		ch <- res{n: n, err: err, buf: buf[:n]}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			return nil, r.err
		}
		return r.buf, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func (c *Client) Refresh(ctx context.Context) error {
	if ctx == nil {
		ctx = context.Background()
	}
	done := make(chan error, 1)
	go func() { _, err := c.tc.SendBindingRequest(); done <- err }()
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (c *Client) Close() error {
	if c.relay != nil {
		_ = c.relay.Close()
	}
	if c.tc != nil {
		c.tc.Close()
	}
	return nil
}

func splitTarget(raw, transport string) (host, tr string, useTLS bool, err error) {
	tr = strings.ToLower(strings.TrimSpace(transport))
	u, perr := url.Parse(strings.TrimSpace(raw))
	hostPart := strings.TrimSpace(raw)
	scheme := ""
	if perr == nil && u != nil && u.Scheme != "" {
		scheme = strings.ToLower(u.Scheme)
		hostPart = u.Host
		if hostPart == "" {
			hostPart = u.Opaque
		}
		if hostPart == "" {
			hostPart = u.Path
		}
		if q := strings.ToLower(u.Query().Get("transport")); q != "" && tr == "" {
			tr = q
		}
	}
	if scheme == "turns" {
		useTLS = true
	}
	if tr == "" {
		tr = "udp"
	}
	if !strings.Contains(hostPart, ":") {
		if useTLS {
			hostPart += ":5349"
		} else {
			hostPart += ":3478"
		}
	}
	if _, _, serr := net.SplitHostPort(hostPart); serr != nil {
		return "", "", false, fmt.Errorf("turn: bad address %q", raw)
	}
	return hostPart, tr, useTLS, nil
}

// ParseURL is exported for provider normalisation.
func ParseURL(raw string) (scheme, host string, port int, transport string, err error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return "", "", 0, "", err
	}
	scheme = strings.ToLower(u.Scheme)
	host = u.Host
	if host == "" {
		host = u.Path
	}
	h, p, err := net.SplitHostPort(host)
	if err != nil {
		h = host
		p = "3478"
		if scheme == "turns" {
			p = "5349"
		}
	}
	port, _ = strconv.Atoi(p)
	transport = u.Query().Get("transport")
	if transport == "" {
		transport = "udp"
	}
	return scheme, h, port, transport, nil
}
