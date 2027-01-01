package baseengine

import (
	"fmt"
	"strconv"
	"strings"
)

func parseConfigPrefixedFlag(args []string, idx *int, cfg *Config, tok string) bool {
	i := *idx
	defer func() { *idx = i }()
	if tok == "-tun-sock" || tok == "--tun-sock" {
		if i+1 < len(args) {
			i++
			cfg.TunSock = args[i]
		}
		return true
	}
	if strings.HasPrefix(tok, "--tun-sock=") {
		cfg.TunSock = strings.TrimPrefix(tok, "--tun-sock=")
		return true
	}
	if tok == "-mtu" || tok == "--mtu" {
		if i+1 < len(args) {
			i++
			if v, err := strconv.Atoi(args[i]); err == nil && v >= 576 && v <= 65535 {
				cfg.MTU = v
			}
		}
		return true
	}
	if strings.HasPrefix(tok, "--mtu=") {
		if v, err := strconv.Atoi(strings.TrimPrefix(tok, "--mtu=")); err == nil && v >= 576 && v <= 65535 {
			cfg.MTU = v
		}
		return true
	}
	if tok == "-warp-config" || tok == "--warp-config" {
		if i+1 < len(args) {
			i++
			cfg.WarpConfig = args[i]
		}
		return true
	}
	if strings.HasPrefix(tok, "--warp-config=") {
		cfg.WarpConfig = strings.TrimPrefix(tok, "--warp-config=")
		return true
	}
	if tok == "-warp-split-domains" || tok == "--warp-split-domains" {
		if i+1 < len(args) {
			i++
			cfg.WarpSplitDomains = splitList(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--warp-split-domains=") {
		cfg.WarpSplitDomains = splitList(strings.TrimPrefix(tok, "--warp-split-domains="))
		return true
	}
	if tok == "-warp-bypass-domains" || tok == "--warp-bypass-domains" {
		if i+1 < len(args) {
			i++
			cfg.WarpBypassDomains = splitList(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--warp-bypass-domains=") {
		cfg.WarpBypassDomains = splitList(strings.TrimPrefix(tok, "--warp-bypass-domains="))
		return true
	}
	if tok == "-direct-domains" || tok == "--direct-domains" {
		if i+1 < len(args) {
			i++
			cfg.DirectDomains = splitList(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--direct-domains=") {
		cfg.DirectDomains = splitList(strings.TrimPrefix(tok, "--direct-domains="))
		return true
	}
	if tok == "--youtube-proxy-ip" || strings.HasPrefix(tok, "--youtube-proxy-ip=") {
		cfg.YouTubeProxyIP = takeIPFlag(args, &i, tok, "--youtube-proxy-ip")
		return true
	}
	if tok == "--ai-dns-ip" || strings.HasPrefix(tok, "--ai-dns-ip=") {
		cfg.AIDNSIP = takeIPFlag(args, &i, tok, "--ai-dns-ip")
		return true
	}
	if tok == "--game-dns-ip" || strings.HasPrefix(tok, "--game-dns-ip=") {
		cfg.GameDNSIP = takeIPFlag(args, &i, tok, "--game-dns-ip")
		return true
	}
	if tok == "--domain-rule" || tok == "-domain-rule" || tok == "--rule" || tok == "-rule" {
		if i+1 < len(args) {
			i++
			if rule, ok := ParseDomainRule(args[i]); ok {
				cfg.DomainRules = append(cfg.DomainRules, rule)
			} else {
				cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректное правило домена: %q", args[i]))
			}
		}
		return true
	}
	if strings.HasPrefix(tok, "--domain-rule=") || strings.HasPrefix(tok, "--rule=") {
		raw := tok[strings.Index(tok, "=")+1:]
		if rule, ok := ParseDomainRule(raw); ok {
			cfg.DomainRules = append(cfg.DomainRules, rule)
		} else {
			cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректное правило домена: %q", raw))
		}
		return true
	}
	if tok == "--race-groups" || tok == "-race-groups" {
		cfg.RaceGroups = true
		return true
	}
	if strings.HasPrefix(tok, "--race-groups=") {
		v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--race-groups=")))
		cfg.RaceGroups = v == "1" || v == "true" || v == "yes" || v == "on"
		return true
	}
	if tok == "--doh-port" || tok == "-doh-port" || tok == "--dot-port" || tok == "-dot-port" {
		if i+1 < len(args) {
			i++
			port := atoiDefault(strings.TrimSpace(args[i]), 0)
			if port < 1 || port > 65535 {
				cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректный порт DNS: %q", args[i]))
			} else if strings.Contains(tok, "dot") {
				cfg.DoTPort = port
			} else {
				cfg.DoHPort = port
			}
		}
		return true
	}
	if strings.HasPrefix(tok, "--doh-port=") || strings.HasPrefix(tok, "--dot-port=") {
		rawPort := strings.TrimSpace(tok[strings.Index(tok, "=")+1:])
		port := atoiDefault(rawPort, 0)
		if port < 1 || port > 65535 {
			cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректный порт DNS: %q", rawPort))
		} else if strings.HasPrefix(tok, "--dot-port") {
			cfg.DoTPort = port
		} else {
			cfg.DoHPort = port
		}
		return true
	}
	if tok == "--dns-no-fallback" || tok == "-dns-no-fallback" {
		cfg.DNSNoFallback = true
		return true
	}
	if strings.HasPrefix(tok, "--dns-no-fallback=") {
		v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--dns-no-fallback=")))
		cfg.DNSNoFallback = v == "1" || v == "true" || v == "yes" || v == "on"
		return true
	}
	if tok == "-direct-ru-domains" || tok == "--direct-ru-domains" {
		cfg.DirectRUDomains = true
		return true
	}
	if strings.HasPrefix(tok, "--direct-ru-domains=") {
		v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--direct-ru-domains=")))
		cfg.DirectRUDomains = v == "1" || v == "true" || v == "yes" || v == "on"
		return true
	}
	if tok == "-warp-youtube" || tok == "--warp-youtube" {
		cfg.WarpYoutube = true
		return true
	}
	if strings.HasPrefix(tok, "--warp-youtube=") {
		v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--warp-youtube=")))
		cfg.WarpYoutube = v == "1" || v == "true" || v == "yes" || v == "on"
		return true
	}
	if tok == "-dns-servers" || tok == "--dns-servers" {
		if i+1 < len(args) {
			i++
			cfg.DNSServers = splitList(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--dns-servers=") {
		cfg.DNSServers = splitList(strings.TrimPrefix(tok, "--dns-servers="))
		return true
	}
	if tok == "--doh-url" || tok == "-doh-url" {
		if i+1 < len(args) {
			i++
			cfg.DoHURL = strings.TrimSpace(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--doh-url=") {
		cfg.DoHURL = strings.TrimSpace(strings.TrimPrefix(tok, "--doh-url="))
		return true
	}
	if tok == "--doh-ip" || tok == "-doh-ip" {
		if i+1 < len(args) {
			i++
			cfg.DoHIP = strings.TrimSpace(args[i])
		}
		return true
	}
	if strings.HasPrefix(tok, "--doh-ip=") {
		cfg.DoHIP = strings.TrimSpace(strings.TrimPrefix(tok, "--doh-ip="))
		return true
	}
	return false
}
