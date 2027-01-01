// Package tunnel is the SwiftSSTP SSTP client engine: TLS + MS-SSTP + PPP
// (MS-CHAPv2) with a packet-level data path. Unlike a host-VPN client it owns
// no interface: Dial returns raw inner IP packets through ReadIP/WriteIP, so
// the same engine feeds a VpnService TUN (Android), a Wintun adapter
// (Windows), a gVisor netstack (proxy mode), or a test harness.
//
// The protocol stack (PPP/MS-CHAPv2/MPPE, SSTP wire codec, crypto binding) is
// vendored from the MIT-licensed veepin project; see NOTICE.
package tunnel

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"strconv"
	"sync"
	"sync/atomic"

	ppp "swiftsstp/internal/ppp"
	"swiftsstp/internal/sstp"
	"swiftsstp/internal/vlog"
)

// Session is a live SSTP tunnel. Safe for concurrent use. One goroutine reads
// the TLS connection; ReadIP consumes the inbound packet queue; WriteIP is
// safe from any goroutine.
type Session struct {
	cfg     Config
	logger  *vlog.Logger
	tlsConn *tls.Conn
	ppp     *ppp.Session

	result Result

	inbound     chan []byte // inbound IP packets, readLoop -> ReadIP
	done        chan struct{}
	ipReady     chan struct{} // closed when IPCP is up
	serverNonce []byte        // server crypto-binding nonce from CallConnectAck
	closeOnce   sync.Once
	closeErr    error
	mu          sync.Mutex // guards closeErr

	writeMu sync.Mutex // one concurrent TLS writer (ReadIP side control + WriteIP)

	up   atomic.Uint64 // inner bytes written to the tunnel
	down atomic.Uint64 // inner bytes read from the tunnel

	onState func(State, error)
}

const inboundQueue = 512

// NewStubSession returns a Session that owns no transport: Counters read zero,
// Wait blocks until Close, and ReadIP/WriteIP fail once it is closed. It gives
// code that consumes a *Session — reconnect managers, UI presenters, tests — a
// real session value to hold without a server behind one.
func NewStubSession() *Session {
	return &Session{
		inbound: make(chan []byte, inboundQueue),
		done:    make(chan struct{}),
		ipReady: make(chan struct{}),
	}
}

// Dial establishes TCP+TLS, performs the MS-SSTP handshake and PPP
// negotiation (LCP, MS-CHAPv2, crypto binding, IPCP), and returns a live
// session plus the negotiated Result. On auth rejection the error satisfies
// IsAuthError.
func Dial(ctx context.Context, cfg Config) (*Session, Result, error) {
	var zero Result
	if err := cfg.validate(); err != nil {
		return nil, zero, err
	}
	logger := vlog.From(cfg.Logger)
	port := cfg.Port
	if port == 0 {
		port = 443
	}
	addr := net.JoinHostPort(cfg.Server, strconv.Itoa(port))

	tlsCfg, err := cfg.tlsConfig()
	if err != nil {
		return nil, zero, err
	}

	var tlsConn *tls.Conn
	switch {
	case cfg.DialConn != nil:
		raw, err := cfg.DialConn("tcp", addr)
		if err != nil {
			return nil, zero, fmt.Errorf("tunnel: dial %s: %w", addr, err)
		}
		tc := tls.Client(raw, tlsCfg)
		if err := tc.HandshakeContext(ctx); err != nil {
			_ = raw.Close()
			return nil, zero, fmt.Errorf("tunnel: tls handshake: %w", err)
		}
		tlsConn = tc
	case cfg.Proxy != nil:
		raw, err := cfg.Proxy.proxyDial(ctx, addr)
		if err != nil {
			return nil, zero, err
		}
		tc := tls.Client(raw, tlsCfg)
		if err := tc.HandshakeContext(ctx); err != nil {
			_ = raw.Close()
			return nil, zero, fmt.Errorf("tunnel: tls handshake via proxy: %w", err)
		}
		tlsConn = tc
	default:
		d := tls.Dialer{Config: tlsCfg}
		conn, err := d.DialContext(ctx, "tcp", addr)
		if err != nil {
			return nil, zero, fmt.Errorf("tunnel: dial %s: %w", addr, err)
		}
		tlsConn = conn.(*tls.Conn)
	}

	var certFP string
	if pcs := tlsConn.ConnectionState().PeerCertificates; len(pcs) > 0 {
		sum := sha256.Sum256(pcs[0].Raw)
		certFP = hex.EncodeToString(sum[:])
	}

	if err := sstp.HTTPHandshake(tlsConn, cfg.Server); err != nil {
		tlsConn.Close()
		return nil, zero, fmt.Errorf("tunnel: HTTP handshake: %w", err)
	}
	if err := sstp.SendCallConnectRequest(tlsConn); err != nil {
		tlsConn.Close()
		return nil, zero, fmt.Errorf("tunnel: CallConnectRequest: %w", err)
	}
	serverNonce, err := sstp.ReadCallConnectAck(tlsConn)
	if err != nil {
		tlsConn.Close()
		return nil, zero, fmt.Errorf("tunnel: CallConnectAck: %w", err)
	}

	s := &Session{
		cfg:         cfg,
		logger:      logger,
		tlsConn:     tlsConn,
		inbound:     make(chan []byte, inboundQueue),
		done:        make(chan struct{}),
		ipReady:     make(chan struct{}),
		serverNonce: serverNonce,
		result:      Result{MTU: effectiveMTU(cfg.MTU), ServerCertSHA256: certFP},
	}
	s.ppp = ppp.New(cfg.Username, cfg.Password, s, s)
	if cfg.MTU != 0 {
		s.ppp.SetMRU(cfg.MTU)
	}
	s.ppp.SetIPv6(cfg.EnableIPv6)
	s.ppp.SetIPv6Strict(cfg.IPv6Strict)

	// Establish within the dial timeout (or caller ctx): wait for IPCP up.
	estCtx := ctx
	if cfg.DialTimeout > 0 {
		var cancel context.CancelFunc
		estCtx, cancel = context.WithTimeout(ctx, cfg.DialTimeout)
		defer cancel()
	}

	s.ppp.Start()
	go s.readLoop()

	select {
	case <-s.ipReady:
	case <-estCtx.Done():
		s.Close()
		return nil, zero, fmt.Errorf("tunnel: establish: %w (%v)", s.establishError(), estCtx.Err())
	case <-s.done:
		s.Close()
		return nil, zero, s.establishError()
	}

	s.startKeepAlive()
	logger.Printf("tunnel: up, local %s peer %s dns %v mtu %d ipv6 %v",
		s.result.LocalIP, s.result.PeerIP, s.result.DNS, s.result.MTU, s.result.IPv6Negotiated)
	return s, s.result, nil
}

// effectiveMTU clamps a user MTU or falls back to the default.
func effectiveMTU(mtu int) int {
	if mtu == 0 {
		return DefaultMTU
	}
	if mtu < 576 {
		return 576
	}
	if mtu > 1500 {
		return 1500
	}
	return mtu
}

// IsAuthError reports whether err is a rejected credential (as opposed to a
// transport/protocol failure), so UIs can prompt for a new password instead
// of retrying blindly.
func IsAuthError(err error) bool { return errors.Is(err, ppp.ErrAuth) }
