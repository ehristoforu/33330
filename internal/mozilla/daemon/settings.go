package daemon

import (
	"errors"
	"fmt"
	"reflect"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

type SettingsPatch struct {
	Transport              *string   `json:"transport"`
	IPVersion              *string   `json:"ip_version"`
	Country                *string   `json:"country"`
	Server                 *string   `json:"server"`
	UpstreamConnections    *int      `json:"upstream_connections"`
	MaxConnections         *int      `json:"max_connections"`
	IdleSleepMinutes       *int      `json:"idle_sleep_minutes"`
	SwitchThresholdPercent *float64  `json:"switch_threshold_percent"`
	APIRelay               *string   `json:"api_relay"`
	APIRelayEnabled        *bool     `json:"api_relay_enabled"`
	APIRelayECH            *string   `json:"api_relay_ech"`
	APIRelayECHConfig      *string   `json:"api_relay_ech_config"`
	GuardianEndpoint       *string   `json:"guardian_endpoint"`
	HelloSplit             *string   `json:"hello_split"`
	Edge                   *string   `json:"edge"`
	UpstreamProxy          *string   `json:"upstream_proxy"`
	UpstreamProxyEnabled   *bool     `json:"upstream_proxy_enabled"`
	UpstreamProxyType      *string   `json:"upstream_proxy_type"`
	UpstreamProxyUsername  *string   `json:"upstream_proxy_username"`
	UpstreamProxyPassword  *string   `json:"upstream_proxy_password"`
	DNSServers             *[]string `json:"dns_servers"`
	SystemDNS              *[]string `json:"system_dns"`
	DNSFallbackToSystem    *bool     `json:"dns_fallback_to_system"`
	Verbose                *bool     `json:"verbose"`
}

type ConfigView struct {
	Transport              string   `json:"transport"`
	IPVersion              string   `json:"ip_version"`
	Country                string   `json:"country"`
	Server                 string   `json:"server"`
	UpstreamConnections    int      `json:"upstream_connections"`
	MaxConnections         int      `json:"max_connections"`
	IdleSleepMinutes       int      `json:"idle_sleep_minutes"`
	SwitchThresholdPercent float64  `json:"switch_threshold_percent"`
	APIRelay               string   `json:"api_relay"`
	APIRelayEnabled        bool     `json:"api_relay_enabled"`
	APIRelayECH            string   `json:"api_relay_ech"`
	APIRelayECHConfig      string   `json:"api_relay_ech_config"`
	GuardianEndpoint       string   `json:"guardian_endpoint"`
	HelloSplit             string   `json:"hello_split"`
	Edge                   string   `json:"edge"`
	UpstreamProxy          string   `json:"upstream_proxy"`
	UpstreamProxyEnabled   bool     `json:"upstream_proxy_enabled"`
	UpstreamProxyType      string   `json:"upstream_proxy_type"`
	UpstreamProxyUsername  string   `json:"upstream_proxy_username"`
	UpstreamProxyPassword  string   `json:"upstream_proxy_password"`
	DNSServers             []string `json:"dns_servers"`
	DNSFallbackToSystem    bool     `json:"dns_fallback_to_system"`
	Verbose                bool     `json:"verbose"`
}

func configView(cfg config.Config) ConfigView {
	servers := append([]string(nil), cfg.DNS.Servers...)
	if servers == nil {
		servers = []string{}
	}
	ech := cfg.Network.APIRelayECH
	if ech == "" {
		ech = config.RelayECHOn
	}
	return ConfigView{
		Transport:              cfg.Proxy.Transport,
		IPVersion:              cfg.Proxy.IPVersion,
		Country:                cfg.Proxy.Country,
		Server:                 cfg.Proxy.Server,
		UpstreamConnections:    cfg.Proxy.UpstreamConnections,
		MaxConnections:         cfg.Proxy.MaxConnections,
		IdleSleepMinutes:       int(cfg.Proxy.IdleSleep.Duration() / time.Minute),
		SwitchThresholdPercent: cfg.Accounts.SwitchThresholdPercent,
		APIRelay:               cfg.Network.APIRelay,
		APIRelayEnabled:        cfg.Network.APIRelayEnabled,
		APIRelayECH:            ech,
		APIRelayECHConfig:      cfg.Network.APIRelayECHConfig,
		GuardianEndpoint:       cfg.Network.GuardianEndpoint,
		HelloSplit:             cfg.Network.HelloSplit,
		Edge:                   cfg.Network.Edge,
		UpstreamProxy:          cfg.Network.UpstreamProxy,
		UpstreamProxyEnabled:   cfg.Network.UpstreamProxyEnabled,
		UpstreamProxyType:      cfg.Network.UpstreamProxyType,
		UpstreamProxyUsername:  cfg.Network.UpstreamProxyUsername,
		UpstreamProxyPassword:  cfg.Network.UpstreamProxyPassword,
		DNSServers:             servers,
		DNSFallbackToSystem:    cfg.DNS.FallbackToSystem,
		Verbose:                cfg.Logging.Verbose,
	}
}

func (d *Daemon) UpdateSettings(p SettingsPatch) error {
	prev := d.config()
	next := prev
	next.Accounts.Order = append([]config.AccountRef(nil), prev.Accounts.Order...)
	next.DNS.Servers = append([]string(nil), prev.DNS.Servers...)

	if p.Transport != nil {
		next.Proxy.Transport = strings.TrimSpace(*p.Transport)
	}
	if p.IPVersion != nil {
		next.Proxy.IPVersion = strings.TrimSpace(*p.IPVersion)
	}
	if p.Country != nil {
		country := strings.TrimSpace(*p.Country)
		if strings.EqualFold(country, "REC") || strings.EqualFold(country, "recommended") {
			country = ""
		}
		next.Proxy.Country = country
	}
	if p.Server != nil {
		next.Proxy.Server = strings.TrimSpace(*p.Server)
	}
	if p.UpstreamConnections != nil {
		next.Proxy.UpstreamConnections = *p.UpstreamConnections
	}
	if p.MaxConnections != nil {
		next.Proxy.MaxConnections = *p.MaxConnections
	}
	if p.IdleSleepMinutes != nil {
		minutes := *p.IdleSleepMinutes
		if minutes < 0 {
			return errors.New("idle_sleep_minutes must not be negative")
		}
		next.Proxy.IdleSleep = config.Duration(time.Duration(minutes) * time.Minute)
	}
	if p.SwitchThresholdPercent != nil {
		next.Accounts.SwitchThresholdPercent = *p.SwitchThresholdPercent
	}
	if p.APIRelay != nil {
		next.Network.APIRelay = strings.TrimSpace(*p.APIRelay)
	}
	if p.APIRelayEnabled != nil {
		next.Network.APIRelayEnabled = *p.APIRelayEnabled
	}
	if p.APIRelayECH != nil {
		next.Network.APIRelayECH = strings.TrimSpace(*p.APIRelayECH)
	}
	if p.APIRelayECHConfig != nil {
		next.Network.APIRelayECHConfig = strings.TrimSpace(*p.APIRelayECHConfig)
	}
	if p.GuardianEndpoint != nil {
		next.Network.GuardianEndpoint = strings.TrimSpace(*p.GuardianEndpoint)
		if next.Network.GuardianEndpoint == "" {
			next.Network.GuardianEndpoint = guardian.DefaultEndpoint
		}
	}
	if p.HelloSplit != nil {
		next.Network.HelloSplit = strings.TrimSpace(*p.HelloSplit)
	}
	if p.Edge != nil {
		next.Network.Edge = strings.TrimSpace(*p.Edge)
	}
	if p.UpstreamProxy != nil {
		next.Network.UpstreamProxy = *p.UpstreamProxy
	}
	if p.UpstreamProxyEnabled != nil {
		next.Network.UpstreamProxyEnabled = *p.UpstreamProxyEnabled
	}
	if p.UpstreamProxyType != nil {
		next.Network.UpstreamProxyType = strings.TrimSpace(*p.UpstreamProxyType)
	}
	if p.UpstreamProxyUsername != nil {
		next.Network.UpstreamProxyUsername = *p.UpstreamProxyUsername
	}
	if p.UpstreamProxyPassword != nil {
		next.Network.UpstreamProxyPassword = *p.UpstreamProxyPassword
	}
	if p.DNSServers != nil {
		servers := make([]string, 0, len(*p.DNSServers))
		for _, s := range *p.DNSServers {
			s = strings.TrimSpace(s)
			if s != "" {
				servers = append(servers, s)
			}
		}
		next.DNS.Servers = servers
	}
	if p.SystemDNS != nil && len(*p.SystemDNS) > 0 {
		setSystemDNS(*p.SystemDNS)
	}
	if p.DNSFallbackToSystem != nil {
		next.DNS.FallbackToSystem = *p.DNSFallbackToSystem
	}
	if p.Verbose != nil {
		next.Logging.Verbose = *p.Verbose
	}
	if next.Proxy.Transport == "" {
		next.Proxy.Transport = "h2"
	}
	if next.Network.HelloSplit == "" {
		next.Network.HelloSplit = "auto"
	}
	if next.Network.APIRelayECH == "" {
		next.Network.APIRelayECH = config.RelayECHOn
	}
	next.Network = config.SettleUpstreamProxy(prev.Network, next.Network)
	next.Proxy.AllowLocked = false
	next.Dashboard.Enabled = false
	next.Version = config.CurrentVersion
	if err := next.Validate(); err != nil {
		return fmt.Errorf("invalid settings: %w", err)
	}
	if reflect.DeepEqual(prev, next) {
		return nil
	}
	if err := saveConfig(d.paths, next); err != nil {
		return err
	}
	if !reflect.DeepEqual(prev.Network, next.Network) ||
		!reflect.DeepEqual(prev.DNS, next.DNS) ||
		prev.Proxy.IPVersion != next.Proxy.IPVersion {
		if err := applyNetwork(next); err != nil {
			return err
		}
	}
	logx.Verbose.Store(next.Logging.Verbose)
	d.mu.Lock()
	d.cfg = next
	e := d.engine
	d.mu.Unlock()
	d.mgr.SetPolicy(accounts.Policy{ThresholdPercent: next.Accounts.SwitchThresholdPercent})
	connectionChanged := !reflect.DeepEqual(prev.Proxy, next.Proxy) ||
		!reflect.DeepEqual(prev.Network, next.Network) ||
		!reflect.DeepEqual(prev.DNS, next.DNS)
	if connectionChanged && e != nil {
		d.Disconnect()
	}
	return nil
}
