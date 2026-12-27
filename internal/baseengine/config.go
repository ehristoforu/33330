package baseengine

import (
	"fmt"
	"strconv"
	"strings"
)

func ParseConfig(args []string) (*Config, error) {
	cfg := defaultConfig()
	cfg.Groups = []*Group{newGroup(0)}
	cur := cfg.Groups[0]
	groupIndex := 0
	for i := 0; i < len(args); i++ {
		tok := strings.TrimSpace(args[i])
		if tok == "" || tok == "desync" || tok == "ciadpi" {
			continue
		}
		if tok == "-tun-sock" || tok == "--tun-sock" {
			if i+1 < len(args) {
				i++
				cfg.TunSock = args[i]
			}
			continue
		}
		if strings.HasPrefix(tok, "--tun-sock=") {
			cfg.TunSock = strings.TrimPrefix(tok, "--tun-sock=")
			continue
		}
		if tok == "-mtu" || tok == "--mtu" {
			if i+1 < len(args) {
				i++
				if v, err := strconv.Atoi(args[i]); err == nil && v >= 576 && v <= 65535 {
					cfg.MTU = v
				}
			}
			continue
		}
		if strings.HasPrefix(tok, "--mtu=") {
			if v, err := strconv.Atoi(strings.TrimPrefix(tok, "--mtu=")); err == nil && v >= 576 && v <= 65535 {
				cfg.MTU = v
			}
			continue
		}
		if tok == "-warp-config" || tok == "--warp-config" {
			if i+1 < len(args) {
				i++
				cfg.WarpConfig = args[i]
			}
			continue
		}
		if strings.HasPrefix(tok, "--warp-config=") {
			cfg.WarpConfig = strings.TrimPrefix(tok, "--warp-config=")
			continue
		}
		if tok == "-warp-split-domains" || tok == "--warp-split-domains" {
			if i+1 < len(args) {
				i++
				cfg.WarpSplitDomains = splitList(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--warp-split-domains=") {
			cfg.WarpSplitDomains = splitList(strings.TrimPrefix(tok, "--warp-split-domains="))
			continue
		}
		if tok == "-warp-bypass-domains" || tok == "--warp-bypass-domains" {
			if i+1 < len(args) {
				i++
				cfg.WarpBypassDomains = splitList(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--warp-bypass-domains=") {
			cfg.WarpBypassDomains = splitList(strings.TrimPrefix(tok, "--warp-bypass-domains="))
			continue
		}
		if tok == "-direct-domains" || tok == "--direct-domains" {
			if i+1 < len(args) {
				i++
				cfg.DirectDomains = splitList(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--direct-domains=") {
			cfg.DirectDomains = splitList(strings.TrimPrefix(tok, "--direct-domains="))
			continue
		}
		if tok == "--youtube-proxy-ip" || strings.HasPrefix(tok, "--youtube-proxy-ip=") {
			cfg.YouTubeProxyIP = takeIPFlag(args, &i, tok, "--youtube-proxy-ip")
			continue
		}
		if tok == "--ai-dns-ip" || strings.HasPrefix(tok, "--ai-dns-ip=") {
			cfg.AIDNSIP = takeIPFlag(args, &i, tok, "--ai-dns-ip")
			continue
		}
		if tok == "--game-dns-ip" || strings.HasPrefix(tok, "--game-dns-ip=") {
			cfg.GameDNSIP = takeIPFlag(args, &i, tok, "--game-dns-ip")
			continue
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
			continue
		}
		if strings.HasPrefix(tok, "--domain-rule=") || strings.HasPrefix(tok, "--rule=") {
			raw := tok[strings.Index(tok, "=")+1:]
			if rule, ok := ParseDomainRule(raw); ok {
				cfg.DomainRules = append(cfg.DomainRules, rule)
			} else {
				cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректное правило домена: %q", raw))
			}
			continue
		}
		if tok == "--race-groups" || tok == "-race-groups" {
			cfg.RaceGroups = true
			continue
		}
		if strings.HasPrefix(tok, "--race-groups=") {
			v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--race-groups=")))
			cfg.RaceGroups = v == "1" || v == "true" || v == "yes" || v == "on"
			continue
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
			continue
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
			continue
		}
		if tok == "--dns-no-fallback" || tok == "-dns-no-fallback" {
			cfg.DNSNoFallback = true
			continue
		}
		if strings.HasPrefix(tok, "--dns-no-fallback=") {
			v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--dns-no-fallback=")))
			cfg.DNSNoFallback = v == "1" || v == "true" || v == "yes" || v == "on"
			continue
		}
		if tok == "-direct-ru-domains" || tok == "--direct-ru-domains" {
			cfg.DirectRUDomains = true
			continue
		}
		if strings.HasPrefix(tok, "--direct-ru-domains=") {
			v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--direct-ru-domains=")))
			cfg.DirectRUDomains = v == "1" || v == "true" || v == "yes" || v == "on"
			continue
		}
		if tok == "-warp-youtube" || tok == "--warp-youtube" {
			cfg.WarpYoutube = true
			continue
		}
		if strings.HasPrefix(tok, "--warp-youtube=") {
			v := strings.ToLower(strings.TrimSpace(strings.TrimPrefix(tok, "--warp-youtube=")))
			cfg.WarpYoutube = v == "1" || v == "true" || v == "yes" || v == "on"
			continue
		}
		if tok == "-dns-servers" || tok == "--dns-servers" {
			if i+1 < len(args) {
				i++
				cfg.DNSServers = splitList(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--dns-servers=") {
			cfg.DNSServers = splitList(strings.TrimPrefix(tok, "--dns-servers="))
			continue
		}
		if tok == "--doh-url" || tok == "-doh-url" {
			if i+1 < len(args) {
				i++
				cfg.DoHURL = strings.TrimSpace(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--doh-url=") {
			cfg.DoHURL = strings.TrimSpace(strings.TrimPrefix(tok, "--doh-url="))
			continue
		}
		if tok == "--doh-ip" || tok == "-doh-ip" {
			if i+1 < len(args) {
				i++
				cfg.DoHIP = strings.TrimSpace(args[i])
			}
			continue
		}
		if strings.HasPrefix(tok, "--doh-ip=") {
			cfg.DoHIP = strings.TrimSpace(strings.TrimPrefix(tok, "--doh-ip="))
			continue
		}
		if strings.HasPrefix(tok, "--") {
			name, val, hasVal := splitLong(tok)
			name = canonicalLongName(name)
			nextArg := func() (string, bool) {
				if hasVal {
					return val, true
				}
				if i+1 < len(args) {
					i++
					return args[i], true
				}
				return "", false
			}
			if name == "auto" || name == "new" {
				if groupHasActions(cur) {
					n := newGroup(groupIndex + 1)
					groupIndex++
					cfg.Groups = append(cfg.Groups, n)
					cur = n
				}
				cur.Detect = 0
				trigger := "t,r,s"
				if hasVal {
					trigger = val
				} else if i+1 < len(args) && !strings.HasPrefix(args[i+1], "-") {
					i++
					trigger = args[i]
				}
				applyDetect(cur, trigger)
				if name == "new" {
					cfg.Warnings = append(cfg.Warnings, "--new mapped to -At,r,s group separator")
				}
				continue
			}
			if defVal, ok := optionalLongDefault(name); ok {
				v := defVal
				if hasVal {
					v = val
				} else if i+1 < len(args) {
					cand := args[i+1]
					if (isPosOptionName(name) && isPosToken(cand)) || (!isPosOptionName(name) && !strings.HasPrefix(cand, "-") && cand != "") {
						i++
						v = cand
					}
				}
				applyLongOption(cfg, cur, name, func() (string, bool) { return v, true }, true)
				continue
			}
			applyLongOption(cfg, cur, name, nextArg, hasVal)
			continue
		}
		if strings.HasPrefix(tok, "-") && len(tok) > 1 {
			pos := 1
			for pos < len(tok) {
				flag := tok[pos]
				pos++
				rest := tok[pos:]
				takeArg := func() (string, bool) {
					if rest != "" {
						pos = len(tok)
						return rest, true
					}
					if i+1 < len(args) {
						i++
						return args[i], true
					}
					return "", false
				}
				takeOptionalPos := func(def string) string {
					if rest != "" {
						pos = len(tok)
						return rest
					}
					if i+1 < len(args) && isPosToken(args[i+1]) {
						i++
						return args[i]
					}
					return def
				}
				switch flag {
				case 'A':
					if groupHasActions(cur) {
						n := newGroup(groupIndex + 1)
						groupIndex++
						cfg.Groups = append(cfg.Groups, n)
						cur = n
					}
					cur.Detect = 0
					trigger := "t,r,s"
					if rest != "" {
						trigger = rest
					} else if i+1 < len(args) && !strings.HasPrefix(args[i+1], "-") {
						i++
						trigger = args[i]
					}
					applyDetect(cur, trigger)
					pos = len(tok)
				case 's':
					applyPart(cur, PartSplit, takeOptionalPos("1+s"))
					pos = len(tok)
				case 'd':
					applyPart(cur, PartDisorder, takeOptionalPos("1"))
					pos = len(tok)
				case 'o':
					applyPart(cur, PartOOB, takeOptionalPos("1"))
					pos = len(tok)
				case 'q':
					applyPart(cur, PartDisOOB, takeOptionalPos("1"))
					pos = len(tok)
				case 'f':
					applyPart(cur, PartFake, takeOptionalPos("-1"))
					pos = len(tok)
				case 'r':
					p := parsePartValue(PartSplit, takeOptionalPos("1+s"))
					cur.TLSRec = append(cur.TLSRec, p)
					cur.TLSRecActive = true
					pos = len(tok)
				case 'O':
					p := parsePartValue(PartNone, takeOptionalPos("0"))
					cur.FakeOffset = p
					pos = len(tok)
				case 'a':
					v, ok := takeArg()
					if !ok {
						v = "4"
					}
					cur.UDPFake = clampInt(atoiDefault(v, 4), 1, 16)
					pos = len(tok)
				case 'W':
					v, ok := takeArg()
					if ok {
						colonCount := strings.Count(v, ":")
						if strings.Contains(v, ".") || colonCount >= 2 {
							parseTimeout(v, cfg, true)
						} else {
							parseWSSize(cur, v, cfg)
						}
					} else {
						cur.WSSize = true
						cur.WSSizeRestore = 2097152
					}
					pos = len(tok)
				case 'i', 'p', 'c', 'b', 'x', 'T', 'K', 'H', 'V', 'R', 'n', 't', 'l', 'Q', 'e', 'M', 'm', 'g', 'u', 'j', 'y', 'I', 'C', 'B', 'P', 'z', 'L':
					v, ok := takeArg()
					if !ok {
						pos = len(tok)
						continue
					}
					applyShortOption(cfg, cur, flag, v)
					pos = len(tok)
				case 'F':
					cfg.TFOMode = true
				case 'N':
					cfg.Resolve = false
				case 'X':
					cfg.IPv6 = false
				case 'U':
					cfg.UDP = false
				case 'S', 'E', 'D', 'h', 'v':
				case 'Y':
					cur.DropSack = true
				case 'Z':
					cfg.WaitSend = true
				case '0':
					cur.RST = true
				default:
					cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("неизвестный флаг -%c", flag))
				}
			}
			continue
		}
	}
	filtered := make([]*Group, 0, len(cfg.Groups))
	for _, g := range cfg.Groups {
		if groupHasActions(g) {
			filtered = append(filtered, g)
		}
	}
	if len(filtered) > 0 {
		cfg.Groups = filtered
	}
	for _, g := range cfg.Groups {
		if g.Rcvbuf > 0 && g.RcvbufRestore <= 0 {
			g.RcvbufRestore = 262144
		}
		if g.DisorderTTL <= 0 {
			g.DisorderTTL = 1
		}
		if g.TTL <= 0 {
			g.TTL = DefaultTTL
		}
		if g.AutoTTLDelta > 0 {
			g.TTLSet = true
		}
		hasFake := false
		for _, p := range g.Parts {
			if p.Mode == PartFake {
				hasFake = true
				break
			}
		}
		if hasFake && g.AutoTTLDelta <= 0 && !g.TTLSet {
			g.AutoTTLDelta = 2
			g.AutoTTLMin = 3
			g.AutoTTLMax = 5
			g.TTLSet = true
		}
		if g.UDPTTL < -1 {
			g.UDPTTL = -1
		}
	}
	if cfg.ListenPort <= 0 || cfg.ListenPort > 65535 {
		cfg.ListenPort = 1080
	}
	if cfg.BufSize < 4096 {
		cfg.BufSize = 4096
	}
	if cfg.MaxOpen <= 0 {
		cfg.MaxOpen = DefaultMaxOpen
	}
	return cfg, nil
}

func splitLong(tok string) (string, string, bool) {
	s := strings.TrimPrefix(tok, "--")
	if idx := strings.IndexByte(s, '='); idx >= 0 {
		return s[:idx], s[idx+1:], true
	}
	return s, "", false
}

func applyDetect(g *Group, v string) {
	for _, part := range strings.Split(v, ",") {
		switch strings.TrimSpace(part) {
		case "t":
			g.Detect |= DetectTO
		case "r":
			g.Detect |= DetectHTTP
		case "s":
			g.Detect |= DetectTLS
		case "c":
			g.Detect |= DetectConn
		}
	}
}

func groupHasActions(g *Group) bool {
	if g == nil {
		return false
	}
	return len(g.Parts) > 0 || len(g.TLSRec) > 0 || g.FakeMod != 0 || g.HostFakeSplit ||
		g.DropQuic || g.QuicUpgrade || g.QuicRand || g.RST || len(g.FakeData) > 0 ||
		len(g.FakeData2) > 0 || g.ModHTTP != 0 || g.MethodEOL || g.TLSPad > 0 ||
		g.WSSize || g.DropSack || g.Rcvbuf > 0 || g.MSS > 0 || g.UDPFake > 0 ||
		g.UDPFake2 > 0 || g.UDPTTL >= 0 || g.UDPPadInc > 0 || g.Proto != 0 ||
		len(g.Hosts) > 0 || g.PortFrom != 0 || len(g.Ports) > 0 || g.TLSMinorSet ||
		len(g.FakeSNI) > 0
}
