package config

import (
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/hellosplit"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
	"github.com/framecraft/framecraft/internal/mozilla/routing"
)

// Validate reports the first invalid setting.
func (c Config) Validate() error {
	p := c.Proxy
	if err := validateListen("proxy.listen", p.Listen); err != nil {
		return err
	}
	if (p.Username == "") != (p.Password == "") {
		return errors.New("proxy.username and proxy.password must be set together")
	}
	if len(p.Username) > 255 || len(p.Password) > 255 {
		return errors.New("proxy.username and proxy.password are limited to 255 bytes")
	}
	if strings.TrimSpace(p.Country) != "" && strings.TrimSpace(p.Server) != "" {
		return errors.New("proxy.country and proxy.server are mutually exclusive")
	}
	if p.Transport != "h2" && p.Transport != "h3" && p.Transport != "h1" {
		return fmt.Errorf("proxy.transport must be \"h2\", \"h3\", or \"h1\", not %q", p.Transport)
	}
	switch p.IPVersion {
	case "", "auto", "dual", "ipv6_first", "ipv4", "ipv6":
	default:
		return fmt.Errorf("proxy.ip_version must be \"auto\", \"dual\", \"ipv6_first\", \"ipv4\", or \"ipv6\", not %q", p.IPVersion)
	}
	if p.UpstreamConnections < 1 {
		return errors.New("proxy.upstream_connections must be at least 1")
	}
	if p.MaxConnections < 0 {
		return errors.New("proxy.max_connections must not be negative (0 disables the limit)")
	}
	if p.IdleSleep != 0 && p.IdleSleep.Duration() < time.Minute {
		return errors.New("proxy.idle_sleep must be 0 (off) or at least 1m")
	}
	a := c.Accounts
	if a.SwitchThresholdPercent <= 0 || a.SwitchThresholdPercent > 100 {
		return errors.New("accounts.switch_threshold_percent must be above 0 and at most 100")
	}
	seen := make(map[string]bool, len(a.Order))
	for _, ref := range a.Order {
		if strings.TrimSpace(ref.ID) == "" {
			return errors.New("accounts.order contains an empty id")
		}
		if seen[ref.ID] {
			return fmt.Errorf("accounts.order lists %q twice", ref.ID)
		}
		seen[ref.ID] = true
	}
	if c.Dashboard.Enabled {
		if err := validateListen("dashboard.listen", c.Dashboard.Listen); err != nil {
			return err
		}
	}
	if (c.Dashboard.Username == "") != (c.Dashboard.PasswordHash == "") {
		return errors.New("dashboard.username and dashboard.password_hash must be set together")
	}
	if err := resolver.Validate(c.DNS.Servers); err != nil {
		return fmt.Errorf("dns.servers: %w", err)
	}
	if err := ValidateRelay(c.Network.APIRelay); err != nil {
		return fmt.Errorf("network.api_relay: %w", err)
	}
	switch c.Network.APIRelayECH {
	case "", RelayECHOff, RelayECHOn, RelayECHRequire:
	default:
		return fmt.Errorf("network.api_relay_ech: %q is not off, on, or require", c.Network.APIRelayECH)
	}
	if _, _, err := ParseECHSource(c.Network.APIRelayECHConfig); err != nil {
		return fmt.Errorf("network.api_relay_ech_config: %w", err)
	}
	if !hellosplit.Valid(c.Network.HelloSplit) {
		return fmt.Errorf("network.hello_split: %q is not auto, off, sni, first-byte, or record", c.Network.HelloSplit)
	}
	if e := strings.TrimSpace(c.Network.Edge); e != "" {
		if _, err := netip.ParsePrefix(e); err != nil {
			if _, err := netip.ParseAddr(e); err != nil {
				return fmt.Errorf("network.edge: %q is not an IP or a range such as 192.0.2.0/24", c.Network.Edge)
			}
		}
	}
	if err := ValidateUpstreamProxy(c.Network, c.Proxy.Listen); err != nil {
		return fmt.Errorf("network.upstream_proxy: %w", err)
	}
	if err := validateWarp(c.Network); err != nil {
		return err
	}
	r := c.Routing
	if err := routing.ValidateRegion(r.Region); err != nil {
		return fmt.Errorf("routing.region: %w", err)
	}
	if err := routing.Validate(r.Direct); err != nil {
		return fmt.Errorf("routing.direct: %w", err)
	}
	if err := routing.Validate(r.Block); err != nil {
		return fmt.Errorf("routing.block: %w", err)
	}
	if err := routing.Validate(r.Warp); err != nil {
		return fmt.Errorf("routing.warp: %w", err)
	}
	if err := routing.Validate(r.Proxy); err != nil {
		return fmt.Errorf("routing.proxy: %w", err)
	}
	for _, name := range r.WarpServices {
		if WarpServiceRules[name] == nil {
			return fmt.Errorf("routing.warp_services: unknown service %q", name)
		}
	}
	for field, u := range map[string]string{"routing.geosite_url": r.GeoSiteURL, "routing.geoip_url": r.GeoIPURL} {
		if !strings.HasPrefix(strings.ToLower(u), "https://") {
			return fmt.Errorf("%s must be an https URL", field)
		}
	}
	if r.UpdateInterval.Duration() < time.Hour {
		return errors.New("routing.update_interval must be at least 1h")
	}
	switch c.SystemProxy.Mode {
	case SystemProxySet, SystemProxyClear, SystemProxyTun:
	default:
		return fmt.Errorf("system_proxy.mode %q is not supported; it must be %q, %q, or %q", c.SystemProxy.Mode, SystemProxySet, SystemProxyClear, SystemProxyTun)
	}
	if c.Tun.MTU != 0 && (c.Tun.MTU < MinTunMTU || c.Tun.MTU > MaxTunMTU) {
		return fmt.Errorf("tun.mtu must be 0 (automatic) or from %d to %d, not %d", MinTunMTU, MaxTunMTU, c.Tun.MTU)
	}
	if len(c.Tun.Programs) > MaxTunPrograms {
		return fmt.Errorf("tun.programs holds at most %d programs", MaxTunPrograms)
	}
	for _, p := range c.Tun.Programs {
		if p.Name == "" || len(p.Name) > 255 || strings.ContainsAny(p.Name, "/\\\x00") {
			return fmt.Errorf("tun.programs: %q is not a program's file name", p.Name)
		}
		if len(p.Path) > 4096 || strings.ContainsRune(p.Path, 0) {
			return fmt.Errorf("tun.programs: the path of %q is not a path", p.Name)
		}
	}
	return nil
}

func validateListen(field, addr string) error {
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return fmt.Errorf("%s %q must be host:port: %w", field, addr, err)
	}
	if port == "" || (host != "" && net.ParseIP(host) == nil && host != "localhost") {
		return fmt.Errorf("%s %q must be an IP address and port", field, addr)
	}
	return nil
}
