package config

import "strings"

// Tun is the TUN mode's own settings (system_proxy.mode "tun").
type Tun struct {
	// Programs skip the VPN while the TUN runs: the TUN service sends their
	// traffic directly, outside it (Windows and Linux).
	Programs []TunProgram `json:"programs"`
	// QUIC carries apps' QUIC (UDP to port 443) through the VPN (the phone's
	// too); by default it is refused, and apps fall back to TCP.
	QUIC bool `json:"quic,omitempty"`
	// MTU is the VPN interface's MTU (the phone's VPN and the desktop's TUN
	// adapter), MinTunMTU to MaxTunMTU; 0 keeps each one's own (1500 on the
	// phone, 9000 on the desktop).
	MTU int `json:"mtu,omitempty"`
}

// The bounds of tun.mtu: IPv6 needs 1280.
const (
	MinTunMTU = 1280
	MaxTunMTU = 9000
)

// TunProgram is a program that skips the VPN.
type TunProgram struct {
	// Name is its executable's file name (steam.exe), compared without
	// case, so that it holds after an update moves the program's folder;
	// or a pattern with * (any text) and ? (one character): steam* is every
	// Steam program (tunapi.MatchProgram).
	Name string `json:"name"`
	// UDPOnly sends only its UDP directly; its TCP still goes through the
	// VPN. For a call or a game on a UDP port Guardian does not carry.
	UDPOnly bool `json:"udp_only,omitempty"`
	// Path is where the program was when it was chosen, for the settings
	// to show; only Name decides, so a program that moved still matches.
	Path string `json:"path,omitempty"`
}

// MaxTunPrograms bounds tun.programs.
const MaxTunPrograms = 200

// CleanTunPrograms keeps each program once (the first), by its file name
// without a folder (a name given with its folder keeps it as its path), and
// drops empty names.
func CleanTunPrograms(programs []TunProgram) []TunProgram {
	out := make([]TunProgram, 0, len(programs))
	seen := map[string]bool{}
	for _, p := range programs {
		name, path := strings.TrimSpace(p.Name), strings.TrimSpace(p.Path)
		if i := strings.LastIndexAny(name, `/\`); i >= 0 {
			if path == "" {
				path = name
			}
			name = name[i+1:]
		}
		key := strings.ToLower(name)
		if name == "" || seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, TunProgram{Name: name, UDPOnly: p.UDPOnly, Path: path})
	}
	return out
}

// SystemProxy is how the computer's apps reach the proxy, the desktop
// app's connection mode: what the tray icon or the app mode does with
// Windows' proxy setting, in the signed-in user's session (v2rayN's two
// choices), or the TUN mode:
//
//	set    point it at the local proxy (HTTP on the SOCKS5 port) while the
//	       proxy runs, and restore the previous one when it stops
//	clear  turn the system proxy off, once when chosen (a setting this
//	       program made is restored first)
//	tun    leave the setting alone (restoring this program's) and send every
//	       app's TCP through the TUN service (cmd/arman-vpn-tun) while the
//	       proxy is on; only the desktop app's core does it
type SystemProxy struct {
	Mode string `json:"mode"`
}

// System proxy modes.
const (
	SystemProxySet   = "set"
	SystemProxyClear = "clear"
	SystemProxyTun   = "tun"
)

// Proxy configures the local SOCKS5 listener and the upstream location.
type Proxy struct {
	// Listen is the local SOCKS5 address.
	Listen string `json:"listen"`
	// Username and Password, when set, require SOCKS5 username/password
	// authentication (RFC 1929) from every client. Both or neither.
	Username string `json:"username"`
	Password string `json:"password"`
	// Country selects the location by code or name; empty selects the
	// recommended location, and "fastest" the location with the lowest
	// measured latency at each start. Mutually exclusive with Server.
	Country string `json:"country"`
	// Server pins an exact upstream host:port.
	Server string `json:"server"`
	// Transport is "h2" (HTTP/2 over TCP), "h3" (HTTP/3 over QUIC), or "h1"
	// (HTTP/1.1 over TLS, a connection per tunnel).
	Transport string `json:"transport"`
	// IPVersion is the IP version of the connections to Guardian servers
	// alone (not the sign-in, the DNS, or the API): "auto" tries IPv4 first
	// and IPv6 when IPv4 does not connect; "dual" both at once (dual-stack);
	// "ipv6_first" IPv6 first, then IPv4; "ipv4" and "ipv6" keep to one.
	// Empty is "auto".
	IPVersion           string `json:"ip_version,omitempty"`
	UpstreamConnections int    `json:"upstream_connections"`
	MaxConnections      int    `json:"max_connections"`
	// IdleSleep, when not 0, lets the proxy sleep after this long without
	// a connection through Guardian: its upstream session closes and the
	// account renews no proxy pass and checks no quota until the next
	// connection, a connection test, or a real-delay test wakes it.
	IdleSleep Duration `json:"idle_sleep"`
	// AllowLocked is ignored: every location is offered, including those
	// the server list marks locked. It stays only so that files and
	// settings requests that still carry it load; it is cleared on load
	// and not written back.
	AllowLocked bool `json:"allow_locked,omitempty"`
}

// Accounts configures multi-account failover.
type Accounts struct {
	// SwitchThresholdPercent is the share of an account's quota after
	// which the next account takes over (90 means 45 GB of 50 GB).
	SwitchThresholdPercent float64 `json:"switch_threshold_percent"`
	// Order lists the accounts by priority.
	Order []AccountRef `json:"order"`
}

// AccountRef places one stored account in the priority order.
type AccountRef struct {
	ID      string `json:"id"`
	Enabled bool   `json:"enabled"`
}

// Dashboard configures the web dashboard. Without a username the
// dashboard does not ask for credentials.
type Dashboard struct {
	Enabled      bool   `json:"enabled"`
	Listen       string `json:"listen"`
	Username     string `json:"username"`
	PasswordHash string `json:"password_hash"`
}

// DNS chooses how this program resolves the host names it connects to
// itself: Mozilla's Fastly proxy servers and the account, Guardian, and
// server-list APIs. Names that SOCKS clients send are resolved by Guardian's
// exit, not here.
type DNS struct {
	// Servers are queried at the same time and the first answer wins:
	// https:// URLs (DNS over HTTPS), tls://host (DNS over TLS), or
	// IP[:port] (plain DNS). Empty uses the system resolver.
	Servers []string `json:"servers"`
	// FallbackToSystem uses the system resolver when every server fails.
	FallbackToSystem bool `json:"fallback_to_system"`
}

// Logging configures log detail.
type Logging struct {
	// Verbose logs CONNECT destinations, which is privacy sensitive.
	Verbose bool `json:"verbose"`
}
