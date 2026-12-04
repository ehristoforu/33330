// Package turn implements the small subset of RFC 5766 needed by Unitt.
package turn

import (
	"bufio"
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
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

type Client struct {
	tr       *transport
	creds    Credentials
	realm    string
	nonce    string
	relay    *net.UDPAddr
	mapped   *net.UDPAddr
	mu       sync.Mutex
	pending  map[string]chan *stunMsg
	dataCh   chan []byte
	closed   chan struct{}
	closeOnce sync.Once
	peerCh   map[string]uint16
	nextChan uint16
	key      []byte
}

type transport struct {
	c      net.Conn
	stream bool
	br     *bufio.Reader
	mu     sync.Mutex
}

func (t *transport) readPacket() ([]byte, error) {
	if !t.stream {
		buf := make([]byte, 65536)
		n, err := t.c.Read(buf)
		if err != nil {
			return nil, err
		}
		return buf[:n], nil
	}
	hdr := make([]byte, 4)
	if _, err := io.ReadFull(t.br, hdr); err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(hdr[2:4]))
	if hdr[0] >= 0x40 && hdr[0] <= 0x7f {
		// RFC 5766 §2.5: over TCP/TLS ChannelData is padded to 4-byte boundary.
		padded := (n + 3) &^ 3
		total := 4 + padded
		if n < 0 || total > 65535 {
			return nil, errSTUN
		}
		buf := make([]byte, total)
		copy(buf[:4], hdr)
		if _, err := io.ReadFull(t.br, buf[4:]); err != nil {
			return nil, err
		}
		return buf[:4+n], nil
	}
	total := 20 + n
	if n < 0 || total > 65535 {
		return nil, errSTUN
	}
	buf := make([]byte, total)
	copy(buf[:4], hdr)
	if _, err := io.ReadFull(t.br, buf[4:]); err != nil {
		return nil, err
	}
	return buf, nil
}

func (t *transport) writePacket(b []byte) error {
	t.mu.Lock()
	defer t.mu.Unlock()
	_, err := t.c.Write(b)
	return err
}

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
		tr, err := dialOne(ctx, raw, opt)
		if err != nil {
			lastErr = err
			continue
		}
		c := &Client{
			tr:      tr,
			creds:   creds,
			realm:   creds.Realm,
			nonce:   creds.Nonce,
			pending: make(map[string]chan *stunMsg),
			dataCh:  make(chan []byte, 512),
			closed:  make(chan struct{}),
			peerCh:  make(map[string]uint16),
			nextChan: 0x4000,
		}
		go c.readLoop()
		return c, nil
	}
	if lastErr == nil {
		lastErr = errors.New("turn: no reachable url")
	}
	return nil, lastErr
}

func dialOne(ctx context.Context, raw string, opt Options) (*transport, error) {
	u, err := url.Parse(raw)
	if err != nil {
		return nil, err
	}
	scheme := strings.ToLower(u.Scheme)
	host := u.Host
	if host == "" {
		host = u.Opaque
	}
	if host == "" {
		host = u.Path
	}
	if !strings.Contains(host, ":") {
		if scheme == "turns" {
			host += ":5349"
		} else {
			host += ":3478"
		}
	}
	tr := strings.ToLower(strings.TrimSpace(opt.Transport))
	if tr == "" {
		if q := strings.ToLower(u.Query().Get("transport")); q != "" {
			tr = q
		} else {
			tr = "udp"
		}
	}
	if scheme == "turns" {
		tr = "tls"
	}
	d := net.Dialer{Timeout: opt.Timeout}
	var conn net.Conn
	if tr == "tcp" || tr == "tls" {
		conn, err = d.DialContext(ctx, "tcp", host)
	} else {
		conn, err = d.DialContext(ctx, "udp", host)
	}
	if err != nil {
		return nil, err
	}
	if tr == "tls" {
		h, _, _ := net.SplitHostPort(host)
		cfg := &tls.Config{ServerName: h, MinVersion: tls.VersionTLS12}
		if opt.FrontSNI != "" && opt.FrontSNI != h {
			cfg.ServerName = opt.FrontSNI
			cfg.InsecureSkipVerify = true
			cfg.VerifyConnection = func(cs tls.ConnectionState) error {
				if len(cs.PeerCertificates) == 0 {
					return errors.New("turn: no certificate")
				}
				return cs.PeerCertificates[0].VerifyHostname(h)
			}
		}
		tc := tls.Client(conn, cfg)
		if err := tc.HandshakeContext(ctx); err != nil {
			conn.Close()
			return nil, err
		}
		conn = tc
	}
	return &transport{c: conn, stream: tr != "udp", br: bufio.NewReader(conn)}, nil
}

func (c *Client) readLoop() {
	for {
		pkt, err := c.tr.readPacket()
		if err != nil {
			c.closeOnce.Do(func() { close(c.closed) })
			return
		}
		if len(pkt) == 0 {
			continue
		}
		if pkt[0] >= 0x40 && pkt[0] <= 0x7f {
			// ChannelData: channel(2), length(2), payload.
			if len(pkt) < 4 {
				continue
			}
			n := int(binary.BigEndian.Uint16(pkt[2:4]))
			if n+4 > len(pkt) {
				continue
			}
			select {
			case c.dataCh <- append([]byte(nil), pkt[4:4+n]...):
			default:
			}
			continue
		}
		m, err := parseSTUN(pkt)
		if err != nil {
			continue
		}
		if m.Type == typeDataIndication {
			if v, ok := m.get(attrData); ok {
				select {
				case c.dataCh <- append([]byte(nil), v...):
				default:
				}
			}
			continue
		}
		key := string(m.TxID[:])
		c.mu.Lock()
		ch := c.pending[key]
		c.mu.Unlock()
		if ch != nil {
			select {
			case ch <- m:
			default:
			}
		}
	}
}

func (c *Client) request(ctx context.Context, m *stunMsg) (*stunMsg, error) {
	if c.creds.Username != "" {
		if _, ok := m.get(attrUsername); !ok {
			m.add(attrUsername, []byte(c.creds.Username))
			if c.realm != "" {
				m.add(attrRealm, []byte(c.realm))
			}
			if c.nonce != "" {
				m.add(attrNonce, []byte(c.nonce))
			}
		}
	}
	key := string(m.TxID[:])
	ch := make(chan *stunMsg, 1)
	c.mu.Lock()
	c.pending[key] = ch
	c.mu.Unlock()
	defer func() {
		c.mu.Lock()
		delete(c.pending, key)
		c.mu.Unlock()
	}()
	var keyBytes []byte
	if c.creds.Username != "" && c.realm != "" {
		keyBytes = longTermKey(c.creds.Username, c.realm, c.creds.Password)
	}
	pkt := m.marshal(keyBytes)
	if err := c.tr.writePacket(pkt); err != nil {
		return nil, err
	}
	if ctx == nil {
		ctx = context.Background()
	}
	select {
	case resp := <-ch:
		return resp, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-c.closed:
		return nil, errors.New("turn: connection closed")
	case <-time.After(10 * time.Second):
		return nil, errors.New("turn: request timeout")
	}
}

func (c *Client) requestWithAuth(ctx context.Context, build func() *stunMsg, errType uint16) (*stunMsg, error) {
	for attempt := 0; attempt < 2; attempt++ {
		m := build()
		resp, err := c.request(ctx, m)
		if err != nil {
			return nil, err
		}
		if resp.Type == errType {
			code, _ := errorCode(resp)
			if (code == 401 || code == 438) && attempt == 0 {
				if v, ok := resp.get(attrRealm); ok {
					c.realm = string(v)
				}
				if v, ok := resp.get(attrNonce); ok {
					c.nonce = string(v)
				}
				continue
			}
		}
		return resp, nil
	}
	return nil, errSTUN
}

// Allocate asks for a relay address.
func (c *Client) Allocate(ctx context.Context) error {
	if ctx == nil {
		ctx = context.Background()
	}
	resp, err := c.requestWithAuth(ctx, func() *stunMsg {
		m := newSTUN(typeAllocateRequest)
		m.addU32(attrRequested, 17<<24)
		m.addU32(attrLifetime, 600)
		return m
	}, typeAllocateError)
	if err != nil {
		return err
	}
	if resp.Type == typeAllocateError {
		code, msg := errorCode(resp)
		return fmt.Errorf("turn: allocate: %d %s", code, msg)
	}
	if resp.Type != typeAllocateSuccess {
		return errSTUN
	}
	if v, ok := resp.get(attrXorRelayed); ok {
		ip, port, err := parseXorAddr(v)
		if err != nil {
			return err
		}
		c.relay = &net.UDPAddr{IP: ip, Port: port}
	}
	if v, ok := resp.get(attrXorMapped); ok {
		if ip, port, err := parseXorAddr(v); err == nil {
			c.mapped = &net.UDPAddr{IP: ip, Port: port}
		}
	}
	return nil
}

func (c *Client) RelayAddr() *net.UDPAddr { return c.relay }
func (c *Client) MappedAddr() *net.UDPAddr { return c.mapped }

func (c *Client) CreatePermission(ctx context.Context, peer *net.UDPAddr) error {
	if peer == nil || peer.IP.To4() == nil {
		return errors.New("turn: IPv4 peer required")
	}
	resp, err := c.requestWithAuth(ctx, func() *stunMsg {
		m := newSTUN(typePermissionReq)
		m.addXorAddr(attrXorPeer, peer.IP.To4(), peer.Port)
		return m
	}, typePermissionErr)
	if err != nil {
		return err
	}
	if resp.Type != typePermissionSucc {
		code, msg := errorCode(resp)
		return fmt.Errorf("turn: permission: %d %s", code, msg)
	}
	return nil
}

func (c *Client) Bind(ctx context.Context, peer *net.UDPAddr) error {
	if err := c.CreatePermission(ctx, peer); err != nil {
		return err
	}
	key := peer.String()
	c.mu.Lock()
	num, ok := c.peerCh[key]
	if !ok {
		num = c.nextChan
		c.nextChan++
		c.peerCh[key] = num
	}
	c.mu.Unlock()
	resp, err := c.requestWithAuth(ctx, func() *stunMsg {
		m := newSTUN(typeChannelBindReq)
		var ch [4]byte
		binary.BigEndian.PutUint16(ch[0:2], num)
		binary.BigEndian.PutUint16(ch[2:4], 0)
		m.add(attrChannelNumber, ch[:])
		m.addXorAddr(attrXorPeer, peer.IP.To4(), peer.Port)
		return m
	}, typeChannelBindErr)
	if err != nil {
		return err
	}
	if resp.Type != typeChannelBindSucc {
		code, msg := errorCode(resp)
		return fmt.Errorf("turn: channel bind: %d %s", code, msg)
	}
	return nil
}

func (c *Client) WriteTo(p []byte, peer *net.UDPAddr) error {
	if len(p) > 65531 {
		return errors.New("turn: payload too large")
	}
	c.mu.Lock()
	num, ok := c.peerCh[peer.String()]
	c.mu.Unlock()
	if ok {
		bufLen := 4 + len(p)
		if c.tr.stream {
			bufLen = 4 + ((len(p) + 3) &^ 3)
		}
		buf := make([]byte, bufLen)
		binary.BigEndian.PutUint16(buf[0:2], num)
		binary.BigEndian.PutUint16(buf[2:4], uint16(len(p)))
		copy(buf[4:], p)
		return c.tr.writePacket(buf)
	}
	m := newSTUN(typeSendIndication)
	m.addXorAddr(attrXorPeer, peer.IP.To4(), peer.Port)
	m.add(attrData, p)
	return c.tr.writePacket(m.marshal(nil))
}

func (c *Client) ReadPacket(ctx context.Context) ([]byte, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	select {
	case p := <-c.dataCh:
		return p, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-c.closed:
		return nil, io.EOF
	}
}

func (c *Client) Refresh(ctx context.Context) error {
	resp, err := c.requestWithAuth(ctx, func() *stunMsg {
		m := newSTUN(typeRefreshRequest)
		m.addU32(attrLifetime, 600)
		return m
	}, typeRefreshError)
	if err != nil {
		return err
	}
	if resp.Type != typeRefreshSuccess {
		code, msg := errorCode(resp)
		return fmt.Errorf("turn: refresh: %d %s", code, msg)
	}
	return nil
}

func (c *Client) Close() error {
	c.closeOnce.Do(func() { close(c.closed) })
	return c.tr.c.Close()
}

func parseXorAddr(v []byte) (net.IP, int, error) {
	if len(v) < 8 {
		return nil, 0, errSTUN
	}
	if v[1] != 0x01 {
		return nil, 0, errSTUN
	}
	port := int(binary.BigEndian.Uint16(v[2:4]) ^ uint16(magicCookie>>16))
	ip := make(net.IP, 4)
	var cookie [4]byte
	binary.BigEndian.PutUint32(cookie[:], magicCookie)
	for i := 0; i < 4; i++ {
		ip[i] = v[4+i] ^ cookie[i]
	}
	return ip, port, nil
}

// ParseURL is exported for provider normalisation.
func ParseURL(raw string) (scheme, host string, port int, transport string, err error) {
	u, err := url.Parse(raw)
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
