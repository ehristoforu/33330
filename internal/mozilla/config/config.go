// Package config holds the persistent settings of the multi-account daemon:
// a single JSON file in the data directory that the CLI creates with
// defaults, the user may edit by hand, and the dashboard updates.
package config

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/hellosplit"
	"github.com/framecraft/framecraft/internal/mozilla/routing"
)

// CurrentVersion is the config schema version written by this build.
const CurrentVersion = 2

// FileName is the config file name inside the data directory.
const FileName = "config.json"

// Default values for a new config file.
const (
	DefaultProxyListen            = "127.0.0.1:10810"
	DefaultDashboardListen        = "127.0.0.1:10820"
	DefaultSwitchThresholdPercent = 95
)

// Fixed settings: values the program uses that are not in config.json.
// They were settings once, and are kept here, in one place, to read and to
// change in the code.
const (
	// ConnectTimeout bounds opening a connection through Guardian: the
	// session to Guardian proxy server, and each connection through it to
	// a site.
	ConnectTimeout = 20 * time.Second
	// HandshakeTimeout is how long an application connecting to the local
	// proxy has to send its SOCKS5 or HTTP request (the site it wants, and
	// the login).
	HandshakeTimeout = 10 * time.Second
	// IdleTimeout closes a connection that carried no data either way for
	// this long. 0: never, since applications such as chats keep quiet
	// connections open on purpose.
	IdleTimeout time.Duration = 0
	// ExitCheckTimeout is how long the public IP check, which runs after
	// every connection test, waits for each service.
	ExitCheckTimeout = 20 * time.Second
	// The proxy start always waits while no network is connected
	// (service.Daemon.mustWaitForNetwork); that was a setting too.
)

// Config is the complete daemon configuration.
type Config struct {
	Version   int       `json:"version"`
	Proxy     Proxy     `json:"proxy"`
	Accounts  Accounts  `json:"accounts"`
	Dashboard Dashboard `json:"dashboard"`
	Network   Network   `json:"network"`
	DNS       DNS       `json:"dns"`
	Routing   Routing   `json:"routing"`
	// SystemProxy is separate from Proxy so that switching it does not
	// restart the proxy.
	SystemProxy SystemProxy `json:"system_proxy"`
	Tun         Tun         `json:"tun"`
	Logging     Logging     `json:"logging"`
}

// Duration is a time.Duration written as a Go duration string ("10s").
type Duration time.Duration

func (d Duration) Duration() time.Duration { return time.Duration(d) }

func (d Duration) MarshalJSON() ([]byte, error) {
	return json.Marshal(time.Duration(d).String())
}

func (d *Duration) UnmarshalJSON(data []byte) error {
	var text string
	if err := json.Unmarshal(data, &text); err != nil {
		return fmt.Errorf("durations are strings such as \"10s\" or \"5m\"")
	}
	parsed, err := time.ParseDuration(strings.TrimSpace(text))
	if err != nil {
		return err
	}
	*d = Duration(parsed)
	return nil
}

// DefaultDNSServers is the "Automatic" choice for the program's own
// lookups: DNS over HTTPS, so a filtering network cannot hijack the names
// of Mozilla's and Guardian account' servers (dns.fallback_to_system still
// uses the system's DNS when none answers).
var DefaultDNSServers = []string{
	"https://1.1.1.1/dns-query",
	"https://8.8.8.8/dns-query",
	"https://9.9.9.9/dns-query",
}

// Default returns the configuration written for a new data directory.
func Default() Config {
	return Config{
		Version: CurrentVersion,
		Proxy: Proxy{
			Listen:              DefaultProxyListen,
			Transport:           "h2",
			IPVersion:           "auto",
			UpstreamConnections: 1,
			MaxConnections:      256,
			IdleSleep:           Duration(DefaultIdleSleep),
		},
		Accounts: Accounts{
			SwitchThresholdPercent: DefaultSwitchThresholdPercent,
			Order:                  []AccountRef{},
		},
		Dashboard: Dashboard{
			Enabled: true,
			Listen:  DefaultDashboardListen,
		},
		Network: Network{
			APIRelayEnabled:    true,
			SharedRelayEnabled: true,
			APIRelayECH:        RelayECHOn,
			GuardianEndpoint:   guardian.DefaultEndpoint,
			HelloSplit:         hellosplit.Auto,
			WarpEnabled:        false,
		},
		DNS: DNS{
			Servers:          append([]string(nil), DefaultDNSServers...),
			FallbackToSystem: true,
		},
		// Proxy only until the user chooses the system proxy; the choice is
		// kept here.
		SystemProxy: SystemProxy{Mode: SystemProxyClear},
		Tun:         Tun{Programs: []TunProgram{}},
		Routing: Routing{
			Region:         routing.NoRegion,
			Direct:         routing.RegionRules(routing.NoRegion),
			Block:          []string{},
			WarpServices:   []string{},
			Warp:           []string{},
			WarpOtherPorts: true,
			GeoSiteURL:     routing.DefaultGeoSiteURL,
			GeoIPURL:       routing.DefaultGeoIPURL,
			UpdateInterval: Duration(DefaultRoutingUpdateInterval),
		},
	}
}

// ResetConnection is cfg with the connection's own settings back at their
// defaults, for a user who changed them and no longer connects (the app's
// Reset settings): how Mozilla is reached (transport, IP version, the
// number of connections), what is done when Mozilla is blocked (WARP, the
// relays, the ClientHello split, the edge address, the upstream proxy),
// the DNS, the VPN interface's MTU and QUIC, and the routing lists (the
// region's usual set). The addresses typed for a personal relay and an
// upstream proxy stay, turned off. The user's own choices stay too: the
// location, the routing region and rules, the
// programs left out of the TUN, the local proxy's address and login, the
// idle sleep, the accounts, the dashboard, the system proxy mode, and the
// log detail.
func ResetConnection(cfg Config) Config {
	def := Default()
	cfg.Proxy.Transport = def.Proxy.Transport
	cfg.Proxy.IPVersion = def.Proxy.IPVersion
	cfg.Proxy.UpstreamConnections = def.Proxy.UpstreamConnections
	cfg.Proxy.MaxConnections = def.Proxy.MaxConnections
	n := def.Network
	n.APIRelay = cfg.Network.APIRelay
	n.UpstreamProxyType = cfg.Network.UpstreamProxyType
	n.UpstreamProxy = cfg.Network.UpstreamProxy
	n.UpstreamProxyUsername = cfg.Network.UpstreamProxyUsername
	n.UpstreamProxyPassword = cfg.Network.UpstreamProxyPassword
	n.APIRelayEnabled = false
	n.UpstreamProxyEnabled = false
	cfg.Network = n
	cfg.DNS = def.DNS
	cfg.Tun.MTU = def.Tun.MTU
	cfg.Tun.QUIC = def.Tun.QUIC
	// The lists the rules read: the region's usual set (the region stays).
	src := routing.RegionSource(cfg.Routing.Region)
	cfg.Routing.GeoSiteURL, cfg.Routing.GeoIPURL = src.GeoSiteURL, src.GeoIPURL
	cfg.Routing.UpdateInterval = def.Routing.UpdateInterval
	return cfg
}

// DefaultIdleSleep is how long the proxy waits without a connection
// through Guardian before it sleeps (proxy.idle_sleep).
const DefaultIdleSleep = 15 * time.Minute

// DefaultRoutingUpdateInterval is how often the routing lists are
// downloaded again.
const DefaultRoutingUpdateInterval = 10 * 24 * time.Hour
