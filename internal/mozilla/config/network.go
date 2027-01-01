package config

import (
	"encoding/base64"
	"errors"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

// Network configures control-plane access.
type Network struct {
	// APIRelay, when set, sends the control-plane requests (FxA, Guardian,
	// the server list, the geo files, and flags) through the user's own
	// relay: an https:// URL that takes the target in its url parameter
	// (docs/relay: a Cloudflare Worker or a PHP file). The VPN traffic
	// never uses it.
	APIRelay string `json:"api_relay"`
	// APIRelayEnabled uses APIRelay (APIRelayInUse): while off, the address
	// stays set. It controls only the personal relay, independently of the
	// shared relay pool. On by default for an address already configured.
	APIRelayEnabled bool `json:"api_relay_enabled"`
	// SharedRelayEnabled allows the manifest's shared Guardian relay pool
	// after HTTP 451 is first retried directly with a doubled path. An
	// enabled personal relay takes priority.
	SharedRelayEnabled bool `json:"shared_relay_enabled"`
	// APIRelayECH hides the relay's name from the network with Encrypted
	// Client Hello (TLS 1.3): "on" (or empty: with ECH when the relay's
	// name has a key, otherwise without; a relay on Cloudflare, a Worker,
	// has one), "require" (no request without ECH), or "off".
	APIRelayECH string `json:"api_relay_ech"`
	// APIRelayECHConfig is where the ECH key comes from: empty, the HTTPS
	// DNS record of the relay's own name; a name, that name's record (for
	// a relay on Cloudflare, any Cloudflare name, such as
	// cloudflare-ech.com); or the key itself, an ECHConfigList in base64.
	APIRelayECHConfig string `json:"api_relay_ech_config"`
	GuardianEndpoint  string `json:"guardian_endpoint"`
	// HelloSplit is how the TLS ClientHello of the connections to Guardian
	// and to the relay goes out, for a network that filters by server name:
	// "off" (or empty: whole), "first-byte", "sni" (cut inside the name), or
	// "record" (two TLS records, cut inside the name).
	HelloSplit string `json:"hello_split"`
	// Edge, when set, is the address Guardian servers are reached at in
	// place of the ones their names resolve to: an IP, or a range (CIDR)
	// from which each connection picks one. The server's name stays the TLS
	// name and the certificate check (proxy.SetEdge).
	Edge string `json:"edge,omitempty"`
	// UpstreamProxy, when set, is the host:port of the user's own proxy, such
	// as a v2ray client on this device: every connection to Guardian and to the
	// control plane goes through it, with the names resolved there, for a
	// network that blocks or slows Guardian servers. UpstreamProxyType is
	// its kind: "socks5", "http" (HTTP CONNECT), or empty to find out which
	// it speaks, SOCKS5 first (resolver.DetectProxy). HTTP/3 is not used
	// then: either carries TCP only. UpstreamProxyUsername and
	// UpstreamProxyPassword are its login, both or neither.
	// UpstreamProxyEnabled uses it (UpstreamProxyInUse): while off, these stay
	// set and the connections go directly.
	// WarpEnabled lets the core reach Guardian through Cloudflare's WARP (the
	// WARP engine beside the core, internal/warp) when Guardian servers do
	// not answer directly: WARP starts a few seconds into a connection that
	// has not got through, and carries it when the direct one fails. Not
	// with an upstream proxy, which takes precedence. On by default.
	WarpEnabled bool `json:"warp_enabled"`
	// WarpOnly sends everything through WARP alone and never connects to
	// Mozilla: for a time when Mozilla's service does not answer at all.
	// The traffic then leaves where WARP does (usually the user's own
	// country), and UDP does not go through. Off by default; the app asks
	// before turning it on.
	WarpOnly bool `json:"warp_only,omitempty"`
	// WarpAlways reaches Mozilla through WARP from the start, never
	// directly, even on a network where Mozilla answers. With WarpEnabled.
	WarpAlways bool `json:"warp_always,omitempty"`
	// WarpSNI, WarpIP, WarpEndpoint, and WarpWay set the WARP engine by
	// hand, for a network whose filter changes faster than the app (empty:
	// automatic). WarpSNI is the server name of its TLS handshake (a host
	// name) in every way; WarpIP the addresses its search tries ("v4",
	// "v6", or "both"); WarpEndpoint a gateway to use without a search (an
	// IP and port); WarpWay the one way to use (evasion.Tunnels' names:
	// "sni", "plain", "fragment", "fragment-fine"); WarpScan how its search
	// picks a gateway (WarpScans; empty: "turbo", the first that answers);
	// WarpMTU the tunnel's inner MTU (576-1500; 0: 1280, the core's
	// default); WarpFingerprint its TLS handshakes' fingerprint
	// (WarpFingerprints; empty: the engine's own).
	WarpSNI         string `json:"warp_sni,omitempty"`
	WarpIP          string `json:"warp_ip,omitempty"`
	WarpEndpoint    string `json:"warp_endpoint,omitempty"`
	WarpWay         string `json:"warp_way,omitempty"`
	WarpScan        string `json:"warp_scan,omitempty"`
	WarpMTU         int    `json:"warp_mtu,omitempty"`
	WarpFingerprint string `json:"warp_fingerprint,omitempty"`
	// WarpTransport is MASQUE's transport ("": HTTP/2; "h3": HTTP/3 over
	// QUIC); WarpNoize the noise before a QUIC handshake (WarpNoizes;
	// HTTP/3 only; empty: the engine's, firewall).
	WarpTransport         string `json:"warp_transport,omitempty"`
	WarpNoize             string `json:"warp_noize,omitempty"`
	UpstreamProxyEnabled  bool   `json:"upstream_proxy_enabled"`
	UpstreamProxyType     string `json:"upstream_proxy_type,omitempty"`
	UpstreamProxy         string `json:"upstream_proxy"`
	UpstreamProxyUsername string `json:"upstream_proxy_username"`
	UpstreamProxyPassword string `json:"upstream_proxy_password"`
}

// CleanUpstreamProxy is network.upstream_proxy as typed or pasted, without the
// spaces and the scheme that may come with it.
func CleanUpstreamProxy(address string) string {
	address = strings.Join(strings.Fields(address), "")
	if _, rest, ok := strings.Cut(address, "://"); ok {
		address = rest
	}
	return strings.TrimSuffix(address, "/")
}

// The kinds of upstream proxy (network.upstream_proxy_type).
const (
	UpstreamSOCKS5 = "socks5"
	UpstreamHTTP   = "http"
)

// UpstreamProxyKind is network.upstream_proxy_type: "socks5", "http", or
// "" to find out which the proxy speaks.
func (n Network) UpstreamProxyKind() string { return n.UpstreamProxyType }

// upstreamScheme is the kind a pasted address names by its scheme
// (socks5://, http://); "" for none or another one.
func upstreamScheme(address string) string {
	scheme, _, ok := strings.Cut(strings.TrimSpace(address), "://")
	if !ok {
		return ""
	}
	switch strings.ToLower(scheme) {
	case "socks5", "socks5h", "socks":
		return UpstreamSOCKS5
	case "http":
		return UpstreamHTTP
	}
	return ""
}

// UpstreamProxyInUse is the address of the upstream proxy while it is on; ""
// connects directly.
func (n Network) UpstreamProxyInUse() string {
	if !n.UpstreamProxyEnabled {
		return ""
	}
	return n.UpstreamProxy
}

// APIRelayInUse is the relay the control-plane requests may use: empty
// while network.api_relay_enabled is off.
func (n Network) APIRelayInUse() string {
	if !n.APIRelayEnabled {
		return ""
	}
	return n.APIRelay
}

// SharedRelayInUse is independent of the personal relay's switch and saved
// address. Only an enabled, nonempty personal relay takes priority.
func (n Network) SharedRelayInUse() bool {
	return n.SharedRelayEnabled && strings.TrimSpace(n.APIRelayInUse()) == ""
}

// SettleUpstreamProxy is the upstream proxy as a client saved it over prev:
// cleaned, on when an address comes where there was none, so that filling it
// in is enough, and off without an address.
func SettleUpstreamProxy(prev, next Network) Network {
	// A pasted socks5:// or http:// address says its kind; without one the
	// kind is found out, unless the client names it.
	if kind := upstreamScheme(next.UpstreamProxy); kind != "" {
		next.UpstreamProxyType = kind
	}
	next.UpstreamProxy = CleanUpstreamProxy(next.UpstreamProxy)
	next.UpstreamProxyUsername = strings.TrimSpace(next.UpstreamProxyUsername)
	next.UpstreamProxyPassword = strings.TrimSpace(next.UpstreamProxyPassword)
	switch {
	case next.UpstreamProxy == "":
		next.UpstreamProxyEnabled = false
	case prev.UpstreamProxy == "":
		next.UpstreamProxyEnabled = true
	}
	return next
}

// ValidateUpstreamProxy checks network.upstream_proxy against proxy.listen:
// empty (none), or the host:port of a SOCKS5 or HTTP proxy that, while it is
// on, is not this program's own port, which would send its connections back
// to itself.
func ValidateUpstreamProxy(n Network, listen string) error {
	switch n.UpstreamProxyType {
	case "", UpstreamSOCKS5, UpstreamHTTP:
	default:
		return fmt.Errorf("upstream_proxy_type %q is neither socks5 nor http", n.UpstreamProxyType)
	}
	if n.UpstreamProxy == "" {
		return nil
	}
	host, port, err := net.SplitHostPort(n.UpstreamProxy)
	if err != nil || host == "" {
		return fmt.Errorf("%q is not host:port", n.UpstreamProxy)
	}
	if p, err := strconv.ParseUint(port, 10, 16); err != nil || p == 0 {
		return fmt.Errorf("%q has no valid port", n.UpstreamProxy)
	}
	if (n.UpstreamProxyUsername == "") != (n.UpstreamProxyPassword == "") {
		return errors.New("the username and the password go together")
	}
	if len(n.UpstreamProxyUsername) > 255 || len(n.UpstreamProxyPassword) > 255 {
		return errors.New("no username or password longer than 255 bytes")
	}
	ip := net.ParseIP(host)
	if n.UpstreamProxyEnabled && (host == "localhost" || (ip != nil && (ip.IsLoopback() || ip.IsUnspecified()))) {
		if _, own, err := net.SplitHostPort(listen); err == nil && own == port {
			return fmt.Errorf("%s is this program's own proxy", n.UpstreamProxy)
		}
	}
	return nil
}

// ValidateRelay checks an API relay URL: empty (none), or https:// with a
// host. Plain http is refused: the sign-in and the account tokens cross
// the relay.
func ValidateRelay(raw string) error {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	u, err := url.Parse(raw)
	if err != nil {
		return err
	}
	if u.Scheme != "https" || u.Host == "" {
		return errors.New("must be an https:// URL (the sign-in and the account tokens cross it)")
	}
	return nil
}

// The network.api_relay_ech choices.
const (
	RelayECHOff     = "off"
	RelayECHOn      = "on"
	RelayECHRequire = "require"
)

// ParseECHSource reads network.api_relay_ech_config: empty (both results
// empty: the relay's own name), a DNS name whose HTTPS record has the key,
// or the key itself, an ECHConfigList in base64.
func ParseECHSource(raw string) (name string, key []byte, err error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return "", nil, nil
	}
	if strings.Contains(raw, ".") && !strings.ContainsAny(raw, "/+=") {
		name = strings.TrimSuffix(strings.ToLower(raw), ".")
		for _, label := range strings.Split(name, ".") {
			if label == "" || len(label) > 63 || strings.Trim(label, "abcdefghijklmnopqrstuvwxyz0123456789-_") != "" {
				return "", nil, fmt.Errorf("%q is not a DNS name", raw)
			}
		}
		return name, nil, nil
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if key, err = enc.DecodeString(raw); err == nil {
			break
		}
	}
	// An ECHConfigList is its own length, then the configs.
	if err != nil || len(key) < 2 || int(key[0])<<8|int(key[1]) != len(key)-2 {
		return "", nil, errors.New("neither a DNS name nor an ECH key (an ECHConfigList in base64)")
	}
	return "", key, nil
}
