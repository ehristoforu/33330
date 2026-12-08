// Package wgmode implements the qWDTT classic client path: DTLS handshake over
// the TURN carrier, GETCONF request, then a local UDP relay (127.0.0.1:9000)
// that the WireGuard device talks to — the same layout as qWDTT: the WG stack
// is a real UDP peer, and the relay pumps its packets through DTLS.
package wgmode

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/pion/dtls/v3"
	"github.com/pion/dtls/v3/pkg/crypto/selfsign"

	"github.com/unitt/unitt/internal/carrier"
)

// LocalPort is the fixed loopback port the WG stack talks to, like qWDTT.
const LocalPort = "9000"

// dtlsConfig repeats the qWDTT client exactly: self-signed client cert,
// EMS-required, single cipher suite, no SNI, MTU 1100, 500ms flight retry.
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

// chanConn adapts a carrier.Channel to net.PacketConn for the DTLS client.
type chanConn struct {
	ch       carrier.Channel
	rdl      atomic.Int64 // unixnano, 0 = none
	wmu      chan struct{}
	closed   chan struct{}
	closedFn func()
	fakeAddr *net.UDPAddr
	sent     atomic.Uint64
	recv     atomic.Uint64
}

// ConnForChannel отдаёт net.Conn поверх carrier-канала (для relay в mode=warp).
func ConnForChannel(ch carrier.Channel) net.Conn { return newChanConn(ch) }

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

// Read implements net.Conn. DTLS needs datagram boundaries; carriers preserve them.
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

// ReadFrom implements net.PacketConn for dtls.Client.
func (c *chanConn) ReadFrom(b []byte) (int, net.Addr, error) {
	n, err := c.Read(b)
	return n, c.fakeAddr, err
}

// WriteTo implements net.PacketConn for dtls.Client.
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

// dialDTLS поднимает DTLS поверх carrier-канала с параметрами qWDTT.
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

// tunnelConn закрывает и DTLS, и лежащий под ним carrier-канал.
type tunnelConn struct {
	net.Conn
	ch   carrier.Channel
	once sync.Once
}

func (t *tunnelConn) Close() error {
	t.once.Do(func() { _ = t.ch.Close() })
	return t.Conn.Close()
}

// FetchConfig runs the DTLS handshake over ch and requests the WG config.
// Returns the ini text and the live DTLS conn (for proxy/device + keepalive).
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

// AuthOnly подключает дополнительный DTLS-поток к уже авторизованному
// устройству (сервер ждёт AUTH, затем первый WG-пакет).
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
		return "FATAL_AUTH: доступ запрещён (" + reason + ")"
	}
}

// WGConfig is the parsed client ini from the server.
type WGConfig struct {
	PrivateKey string
	Address    string
	DNS        string
	MTU        int
	PeerPublic string
	AllowedIPs string
	Endpoint   string
	Keepalive  int
	// Awg — параметры AmneziaWG как есть, ключ → значение из [Interface].
	Awg map[string]string
}

// awgKeys — имя в ini (без 「_」 и регистра) → UAPI-ключ AmneziaWG.
var awgKeys = map[string]string{
	"jc": "jc", "jmin": "jmin", "jmax": "jmax",
	"s1": "s1", "s2": "s2", "s3": "s3", "s4": "s4",
	"h1": "h1", "h2": "h2", "h3": "h3", "h4": "h4",
	"i1": "i1", "i2": "i2", "i3": "i3", "i4": "i4", "i5": "i5",
	"contentpaddingaddition": "content_padding_addition",
	"randomtrailers":         "random_trailers",
	"disablecookies":         "disable_cookies",
	"headerprotectionkey":    "header_protection_key",
	"rekeyaftertime":         "rekey_after_time",
	"rekeytimeout":           "rekey_timeout",
	"rejectaftertime":        "reject_after_time",
	"keepalivetimeout":       "keepalive_timeout",
	"maxhandshakeattempts":   "max_handshake_attempts",
}

// awgValue приводит on/off к виду, который ждёт UAPI.
func awgValue(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "on", "true", "yes":
		return "true"
	case "off", "false", "no":
		return "false"
	}
	return v
}

func ParseWGConfig(ini string) (WGConfig, error) {
	var c WGConfig
	section := ""
	for _, line := range strings.Split(ini, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section = strings.ToLower(strings.Trim(line, "[]"))
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		k, v = strings.ToLower(strings.TrimSpace(k)), strings.TrimSpace(v)
		set := func(dst *string) { *dst = v }
		switch section + "/" + k {
		case "interface/privatekey":
			set(&c.PrivateKey)
		case "interface/address":
			set(&c.Address)
		case "interface/dns":
			set(&c.DNS)
		case "interface/mtu":
			if n, err := strconv.Atoi(v); err == nil {
				c.MTU = n
			}
		default:
			awk := strings.ReplaceAll(k, "_", "")
			awk = strings.ReplaceAll(awk, "-", "")
			if uapi, ok := awgKeys[awk]; ok && strings.HasPrefix(section, "interface") {
				if c.Awg == nil {
					c.Awg = make(map[string]string)
				}
				c.Awg[uapi] = awgValue(v)
			}
		case "peer/publickey":
			set(&c.PeerPublic)
		case "peer/allowedips":
			set(&c.AllowedIPs)
		case "peer/endpoint":
			set(&c.Endpoint)
		case "peer/persistentkeepalive":
			// AWG 3.x допускает диапазон "25-35" — берём нижнюю границу.
			low := v
			if i := strings.IndexByte(low, '-'); i > 0 {
				low = low[:i]
			}
			if n, err := strconv.Atoi(strings.TrimSpace(low)); err == nil {
				c.Keepalive = n
			}
		}
	}
	if c.PrivateKey == "" || c.Address == "" || c.PeerPublic == "" {
		return c, fmt.Errorf("wgmode: incomplete config")
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	return c, nil
}

// Keepalive sends 0xFF-prefixed random packets like the qWDTT client; the
// server answers with a 1-byte 0xFF pong.
func Keepalive(ctx context.Context, dtlsConn net.Conn) {
	for {
		select {
		case <-ctx.Done():
			return
		case <-time.After(15 * time.Second):
		}
		n := 25 + randIntn(20)
		pkt := make([]byte, n)
		for i := range pkt {
			pkt[i] = 0xFF
		}
		randRead(pkt[1:])
		_ = dtlsConn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		_, _ = dtlsConn.Write(pkt)
	}
}

// ProxyLocal bridges the DTLS conn and a loopback UDP socket (desktop mode).
// Packets arriving from the server go to local; local packets go to the server.
func ProxyLocal(ctx context.Context, dtlsConn net.Conn, listenAddr string) error {
	// SO_REUSEADDR, как в qWDTT: после режима raw порт 9000 может ещё держать
	// предыдущий процесс, и без этого relay не поднимается — WG «подключён»,
	// но трафика нет.
	lconf := net.ListenConfig{Control: func(_, _ string, c syscall.RawConn) error {
		var serr error
		if err := c.Control(func(fd uintptr) {
			serr = syscall.SetsockoptInt(int(fd), syscall.SOL_SOCKET, syscall.SO_REUSEADDR, 1)
		}); err != nil {
			return err
		}
		return serr
	}}
	pc, err := lconf.ListenPacket(ctx, "udp", listenAddr)
	if err != nil {
		return err
	}
	lc := pc.(*net.UDPConn)
	defer lc.Close()
	fmt.Printf("STAGE|wg|relay|%s\n", listenAddr)
	go Keepalive(ctx, dtlsConn)
	var up, down atomic.Int64
	go func() {
		t := time.NewTicker(10 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				fmt.Printf("STAGE|wg|relay up=%d down=%d\n", up.Load(), down.Load())
			}
		}
	}()
	errCh := make(chan error, 2)
	var peer atomic.Pointer[net.UDPAddr]
	go func() {
		buf := make([]byte, 65536)
		for {
			n, addr, err := lc.ReadFromUDP(buf)
			if err != nil {
				errCh <- err
				return
			}
			peer.Store(addr)
			_ = dtlsConn.SetWriteDeadline(time.Now().Add(10 * time.Second))
			if _, err := dtlsConn.Write(buf[:n]); err != nil {
				errCh <- err
				return
			}
			up.Add(int64(n))
		}
	}()
	go func() {
		buf := make([]byte, 65536)
		for {
			_ = dtlsConn.SetReadDeadline(time.Now().Add(35 * time.Second))
			n, err := dtlsConn.Read(buf)
			if err != nil {
				if ne, ok := err.(net.Error); ok && ne.Timeout() {
					continue // idle, не смерть туннеля
				}
				errCh <- err
				return
			}
			if n == 1 && buf[0] == 0xFF {
				continue // keepalive pong
			}
			dst := peer.Load()
			if dst == nil {
				continue
			}
			if _, err := lc.WriteToUDP(buf[:n], dst); err != nil {
				errCh <- err
				return
			}
			down.Add(int64(n))
		}
	}()
	select {
	case <-ctx.Done():
		return nil
	case err := <-errCh:
		return err
	}
}

// SelfSignedServerCert issues a throwaway cert for tests.
func SelfSignedServerCert() (tls.Certificate, error) { return selfsign.GenerateSelfSigned() }

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
