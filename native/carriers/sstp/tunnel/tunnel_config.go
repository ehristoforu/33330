package tunnel

import (
	"crypto/tls"
	"crypto/x509"
	"errors"
	"log/slog"
	"net"
	"time"
)

// TLSMode selects how the server certificate is treated. SSTP's inner auth
// (MS-CHAPv2) mutually authenticates the peers regardless: a server that
// cannot prove knowledge of the password cannot complete the handshake even
// with verification off. The certificate layer protects metadata (username
// travels inside the TLS channel but MS-CHAPv2 is challenge-response).
type TLSMode int

const (
	// TLSVerify performs standard chain + hostname verification (default).
	TLSVerify TLSMode = iota
	// TLSInsecure accepts any certificate — self-signed servers, no CA
	// management; suitable for servers with self-signed certificates.
	TLSInsecure
	// TLSCustomCA verifies against exactly the PEM certificates in
	// Config.CACerts (a pinned private CA), ignoring the system store.
	TLSCustomCA
)

// DefaultMTU is the inner MTU when Config.MTU is 0. 1400 leaves room for
// MPPE and PPP framing inside a TLS record on a typical path.
const DefaultMTU = 1400

// Config parameters for one SSTP tunnel. Only Server/Username/Password are
// required.
type Config struct {
	Server   string // host or IP (no port)
	Port     int    // 0 = 443
	SNI      string // TLS Server Name Indication; empty = Server (even for IPs)
	Username string
	Password string

	TLSMode TLSMode
	CACerts []byte // PEM bundle, required for TLSCustomCA

	MTU int // inner MTU; 0 = DefaultMTU

	// EnableIPv6 negotiates IPv6CP (RFC 5072) alongside IPCP. Servers that do
	// not implement IPv6CP (SoftEther, most SSTP deployments) are not fatal:
	// the tunnel comes up IPv4-only with Result.IPv6Negotiated false, unless
	// IPv6Strict is also set.
	EnableIPv6 bool
	// IPv6Strict fails the dial when IPv6CP does not complete, instead of
	// degrading to IPv4-only. Meaningful only with EnableIPv6.
	IPv6Strict bool

	DialTimeout time.Duration // 0 = 20s for the TCP+TLS+PPP establishment
	KeepAlive   time.Duration // LCP echo interval; 0 = 30s, negative disables

	// DialConn, when non-nil, supplies the raw TCP connection instead of the
	// internal tls.Dialer. Dial dials via this function (typically a plain
	// net.Dialer, possibly with the socket already protected from routing by
	// a VPN) and then wraps the returned conn with tls.Client using this
	// config's tlsConfig, so SNI, MinVersion and verification mode are
	// unchanged. The conn must already be connected to Server:Port.
	DialConn func(network, addr string) (net.Conn, error)

	// Proxy routes the outer transport through an upstream HTTP CONNECT or
	// SOCKS5 proxy. Ignored when DialConn is
	// set (DialConn wins — it already owns connection establishment).
	Proxy *ProxyConfig

	Logger *slog.Logger
}

func (c *Config) validate() error {
	if c.Server == "" {
		return errors.New("tunnel: server is required")
	}
	if c.Username == "" || c.Password == "" {
		return errors.New("tunnel: username and password are required")
	}
	if c.TLSMode == TLSCustomCA && len(c.CACerts) == 0 {
		return errors.New("tunnel: TLSCustomCA requires CACerts")
	}
	return nil
}

// tlsConfig builds the crypto/tls configuration for this tunnel.
func (c *Config) tlsConfig() (*tls.Config, error) {
	sni := c.SNI
	if sni == "" {
		sni = c.Server
	}
	tc := &tls.Config{ServerName: sni, MinVersion: tls.VersionTLS12}
	switch c.TLSMode {
	case TLSInsecure:
		tc.InsecureSkipVerify = true //nolint:gosec // explicit user opt-in
	case TLSCustomCA:
		pool := x509.NewCertPool()
		if !pool.AppendCertsFromPEM(c.CACerts) {
			return nil, errors.New("tunnel: no certificates parsed from CACerts")
		}
		tc.RootCAs = pool
		// A pinned private CA often issues for an internal name; hostname
		// checks still apply against SNI, which is the point of the SNI knob.
	}
	return tc, nil
}

// State is the lifecycle state reported to OnState.
type State int

const (
	StateConnecting State = iota
	StateConnected
	StateClosed
)

func (s State) String() string {
	switch s {
	case StateConnecting:
		return "connecting"
	case StateConnected:
		return "connected"
	case StateClosed:
		return "closed"
	}
	return "unknown"
}

// Result is what the server assigned, for the caller to apply wherever it
// terminates the inner packets (VpnService addresses/DNS, Wintun config,
// netstack stack config).
type Result struct {
	LocalIP net.IP // our inner address
	PeerIP  net.IP // server inner address (point-to-point peer)
	DNS     []net.IP
	MTU     int

	// LocalIP6/PeerIP6 are the IPv6CP-negotiated interface identifiers (RFC
	// 5072), not full addresses: each side forms its own address from its IID,
	// typically the link-local fe80::/64 plus LocalIP6. Both are nil unless
	// IPv6Negotiated is true.
	LocalIP6 net.IP
	PeerIP6  net.IP
	// IPv6Negotiated reports whether IPv6CP completed. A server without IPv6CP
	// support leaves it false and the tunnel carries IPv4 — unless
	// Config.IPv6Strict, which fails the dial instead of degrading.
	IPv6Negotiated bool

	ServerCertSHA256 string // fingerprint of the presented cert, for pinning UIs
}
