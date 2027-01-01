package main

import (
	"crypto/ed25519"
	"encoding/base64"
	"encoding/json"
	"errors"
	"log/slog"
	"net/netip"
	"os"
	"strings"
	"time"

	"github.com/getlantern/soar"
)

type settings struct {
	Transport            string `json:"transport"`
	Discovery            bool   `json:"discovery"`
	Country              string `json:"country"`
	DiscoveryWant        int    `json:"discoveryWant"`
	DiscoveryConcurrency int    `json:"discoveryConcurrency"`
	DiscoveryPaceMs      int    `json:"discoveryPaceMs"`
	SafeQName            int    `json:"safeQName"`
	MaxQName             int    `json:"maxQName"`
	MaxAnswer            int    `json:"maxAnswer"`
	HoldMs               int    `json:"holdMs"`
	MaxInflight          int    `json:"maxInflight"`
	MaxPathWindow        int    `json:"maxPathWindow"`
	MaxStreams           int    `json:"maxStreams"`
	StreamWindowKiB      int    `json:"streamWindowKiB"`
	SendBufferKiB        int    `json:"sendBufferKiB"`
	SessionIdleSeconds   int    `json:"sessionIdleSeconds"`
	DialTimeoutSeconds   int    `json:"dialTimeoutSeconds"`
}

type profile struct {
	Domain          string   `json:"domain"`
	ServerKey       string   `json:"server_public_key"`
	Resolvers       []string `json:"resolvers"`
	SystemResolvers []string `json:"system_resolvers"`
	Soar            settings `json:"soar"`
	SOCKS           string   `json:"socks"`
	SOCKSUser       string   `json:"socks_user"`
	SOCKSPass       string   `json:"socks_pass"`
}

func defaultSettings() settings {
	return settings{
		Transport:            "auto",
		Discovery:            true,
		Country:              "IR",
		DiscoveryWant:        2,
		DiscoveryConcurrency: 2,
		DiscoveryPaceMs:      1000,
		SafeQName:            101,
		MaxQName:             253,
		MaxAnswer:            1232,
		HoldMs:               500,
		MaxInflight:          128,
		MaxPathWindow:        32,
		MaxStreams:           128,
		StreamWindowKiB:      256,
		SendBufferKiB:        64,
		SessionIdleSeconds:   90,
		DialTimeoutSeconds:   90,
	}
}

func clamp(value, low, high int) int {
	if value < low {
		return low
	}
	if value > high {
		return high
	}
	return value
}

func (s *settings) normalize() {
	switch s.Transport {
	case "auto", "on", "only", "off":
	default:
		s.Transport = "auto"
	}
	s.Country = strings.ToUpper(strings.TrimSpace(s.Country))
	if len(s.Country) != 2 || s.Country[0] < 'A' || s.Country[0] > 'Z' || s.Country[1] < 'A' || s.Country[1] > 'Z' {
		s.Country = ""
	}
	s.DiscoveryWant = clamp(s.DiscoveryWant, 1, 32)
	s.DiscoveryConcurrency = clamp(s.DiscoveryConcurrency, 1, 16)
	s.DiscoveryPaceMs = clamp(s.DiscoveryPaceMs, 100, 5000)
	s.MaxQName = clamp(s.MaxQName, 101, 253)
	s.SafeQName = clamp(s.SafeQName, 101, s.MaxQName)
	s.MaxAnswer = clamp(s.MaxAnswer, 512, 1232)
	s.HoldMs = clamp(s.HoldMs, 100, 1500)
	s.MaxInflight = clamp(s.MaxInflight, 8, 1024)
	s.MaxPathWindow = clamp(s.MaxPathWindow, 2, 128)
	s.MaxStreams = clamp(s.MaxStreams, 8, 256)
	s.StreamWindowKiB = clamp(s.StreamWindowKiB, 64, 1024)
	s.SendBufferKiB = clamp(s.SendBufferKiB, 32, 1024)
	s.SessionIdleSeconds = clamp(s.SessionIdleSeconds, 15, 110)
	s.DialTimeoutSeconds = clamp(s.DialTimeoutSeconds, 5, 120)
}

func normalizeZone(raw string) (string, error) {
	zone := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(raw), "."))
	if len(zone) < 3 || len(zone) > 45 || !strings.Contains(zone, ".") {
		return "", errors.New("use one lowercase ASCII tunnel domain, maximum 45 characters")
	}
	for _, label := range strings.Split(zone, ".") {
		if label == "" || len(label) > 63 || strings.HasPrefix(label, "-") || strings.HasSuffix(label, "-") {
			return "", errors.New("invalid tunnel domain")
		}
		for _, ch := range label {
			if !(ch >= 'a' && ch <= 'z' || ch >= '0' && ch <= '9' || ch == '-') {
				return "", errors.New("tunnel domain must use ASCII letters, numbers, dots and hyphens")
			}
		}
	}
	return zone, nil
}

func resolverAddresses(lists ...[]string) []string {
	seen := make(map[string]bool)
	var out []string
	for _, list := range lists {
		for _, raw := range list {
			r := strings.TrimPrefix(strings.TrimSpace(raw), "udp://")
			var address string
			if ip, err := netip.ParseAddr(r); err == nil {
				address = netip.AddrPortFrom(ip, 53).String()
			} else if ap, err := netip.ParseAddrPort(r); err == nil && ap.Port() != 0 {
				address = ap.String()
			} else {
				continue
			}
			if !seen[address] {
				seen[address] = true
				out = append(out, address)
			}
		}
	}
	return out
}

func resolverPlan(enabled bool, configured []string) ([]string, []string) {
	if !enabled || len(configured) <= 8 {
		return configured, nil
	}
	initial := append([]string(nil), configured[:8]...)
	candidates := append([]string(nil), configured[8:]...)
	return initial, candidates
}

func readProfile(path string) (profile, error) {
	p := profile{Soar: defaultSettings()}
	data, err := os.ReadFile(path)
	if err != nil || len(data) > 1<<20 {
		return p, errors.New("invalid configuration")
	}
	if err := json.Unmarshal(data, &p); err != nil {
		return p, errors.New("invalid configuration")
	}
	zone, err := normalizeZone(p.Domain)
	if err != nil {
		return p, err
	}
	p.Domain = zone
	p.Soar.normalize()
	key, err := base64.StdEncoding.DecodeString(strings.TrimSpace(p.ServerKey))
	if err != nil || len(key) != ed25519.PublicKeySize {
		return p, errors.New("server public key must be a base64 32-byte Ed25519 key")
	}
	p.ServerKey = base64.StdEncoding.EncodeToString(key)
	return p, nil
}

func (p profile) clientConfig(configured []string, logger *slog.Logger) soar.Config {
	key, _ := base64.StdEncoding.DecodeString(p.ServerKey)
	initial, candidates := resolverPlan(p.Soar.Discovery, configured)
	s := p.Soar
	return soar.Config{
		Zone:          p.Domain,
		ServerKey:     ed25519.PublicKey(key),
		Resolvers:     initial,
		TCP:           s.Transport,
		SafeQName:     s.SafeQName,
		MaxQName:      s.MaxQName,
		MaxAnswer:     s.MaxAnswer,
		Hold:          time.Duration(s.HoldMs) * time.Millisecond,
		MaxInflight:   s.MaxInflight,
		MaxPathWindow: s.MaxPathWindow,
		MaxStreams:    s.MaxStreams,
		StreamWindow:  uint64(s.StreamWindowKiB) * 1024,
		SendBuffer:    s.SendBufferKiB * 1024,
		SessionIdle:   time.Duration(s.SessionIdleSeconds) * time.Second,
		Discovery: soar.Discovery{
			Enabled:     s.Discovery,
			Country:     s.Country,
			Candidates:  candidates,
			Want:        s.DiscoveryWant,
			Concurrency: s.DiscoveryConcurrency,
			Pace:        time.Duration(s.DiscoveryPaceMs) * time.Millisecond,
		},
		Logger: logger,
	}
}
