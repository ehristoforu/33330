package baseengine

import (
	"fmt"
	"strconv"
	"strings"
)

func canonicalLongName(name string) string {
	switch name {
	case "multisplit":
		return "split"
	case "multidisorder":
		return "disorder"
	case "fake-host":
		return "fake-sni"
	case "tls-mod":
		return "fake-tls-mod"
	case "tls-minor":
		return "tlsminor"
	case "anti-16kb":
		return "wssize"
	case "tiny-mss":
		return "mss"
	}
	return name
}

func optionalLongDefault(name string) (string, bool) {
	switch name {
	case "split":
		return "1+s", true
	case "disorder", "oob", "disoob":
		return "1", true
	case "fake":
		return "-1", true
	case "tlsrec":
		return "1+s", true
	case "hostfakesplit":
		return "", true
	case "fake-offset":
		return "0", true
	case "udp-fake":
		return "4", true
	case "autottl":
		return "2:3-5", true
	case "wssize":
		return "", true
	case "mss":
		return "216", true
	case "circular-cfg":
		return "3:90", true
	}
	return "", false
}

func isPosOptionName(name string) bool {
	switch name {
	case "split", "disorder", "oob", "disoob", "fake", "tlsrec", "fake-offset":
		return true
	}
	return false
}

func isPosToken(raw string) bool {
	s := strings.ToLower(strings.TrimSpace(raw))
	if s == "" {
		return false
	}
	if (s[0] >= '0' && s[0] <= '9') || (len(s) >= 2 && s[0] == '-' && s[1] >= '0' && s[1] <= '9') {
		return true
	}
	for _, alias := range []string{"midsld", "endsld", "endhost", "sniext", "host"} {
		if s == alias || strings.HasPrefix(s, alias+"+") || strings.HasPrefix(s, alias+"-") {
			return true
		}
	}
	return false
}

func clampInt(v, lo, hi int) int {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

func applyLongOption(cfg *Config, g *Group, name string, next func() (string, bool), hasInline bool) {
	switch name {
	case "ip":
		if v, ok := next(); ok {
			cfg.ListenIP = v
		}
	case "port":
		if v, ok := next(); ok {
			cfg.ListenPort = atoiDefault(v, cfg.ListenPort)
		}
	case "max-conn":
		if v, ok := next(); ok {
			cfg.MaxOpen = atoiDefault(v, cfg.MaxOpen)
		}
	case "buf-size":
		if v, ok := next(); ok {
			cfg.BufSize = atoiDefault(v, cfg.BufSize)
		}
	case "debug":
		if v, ok := next(); ok {
			cfg.Debug = atoiDefault(v, 0)
		}
	case "no-domain":
		cfg.Resolve = false
	case "no-ipv6":
		cfg.IPv6 = false
	case "no-udp":
		cfg.UDP = false
	case "conn-ip":
		if v, ok := next(); ok {
			cfg.BindIP = v
		}
	case "tfo":
		cfg.TFOMode = true
	case "auto-mode":
		if v, ok := next(); ok {
			applyAutoMode(g, v)
		}
	case "cache-ttl":
		if v, ok := next(); ok {
			cfg.CacheTTL = atoiDefault(v, cfg.CacheTTL)
		}
	case "cache-file":
		if v, ok := next(); ok {
			cfg.HostCacheFile = v
		}
	case "tcp-timeout":
		if v, ok := next(); ok {
			parseTimeout(v, cfg, false)
		}
	case "tls-timeout":
		if v, ok := next(); ok {
			parseTimeout(v, cfg, true)
		}
	case "proto", "payload":
		if v, ok := next(); ok {
			applyProto(g, v)
		}
	case "hosts":
		if v, ok := next(); ok {
			g.Hosts = append(g.Hosts, parseHosts(v)...)
		}
	case "ipset":
		if _, ok := next(); ok {
		}
	case "pf":
		if v, ok := next(); ok {
			applyPortFilters(g, v)
		}
	case "round":
		if v, ok := next(); ok {
			parseRounds(g, v)
		}
	case "split":
		if v, ok := next(); ok {
			applyPart(g, PartSplit, v)
		}
	case "disorder":
		if v, ok := next(); ok {
			applyPart(g, PartDisorder, v)
		}
	case "oob":
		if v, ok := next(); ok {
			applyPart(g, PartOOB, v)
		}
	case "disoob":
		if v, ok := next(); ok {
			applyPart(g, PartDisOOB, v)
		}
	case "fake":
		if v, ok := next(); ok {
			applyPart(g, PartFake, v)
		}
	case "md5sig":
	case "fake-sni":
		if v, ok := next(); ok && strings.TrimSpace(v) != "" {
			g.FakeSNI = append(g.FakeSNI, normalizeFakeSNI(v))
		}
	case "ttl":
		if v, ok := next(); ok {
			g.TTL = clampInt(atoiDefault(v, g.TTL), 1, 16)
			g.TTLSet = true
		}
	case "disorder-ttl":
		if v, ok := next(); ok {
			g.DisorderTTL = clampInt(atoiDefault(v, g.DisorderTTL), 1, 16)
		}
	case "fake-data":
		if v, ok := next(); ok {
			if data, ok := loadBlob(v); ok {
				g.FakeData = data
			}
		}
	case "fake-offset":
		if v, ok := next(); ok {
			p := parsePartValue(PartNone, v)
			p.Mode = PartNone
			g.FakeOffset = p
		}
	case "fake-tls-mod":
		if v, ok := next(); ok {
			applyFakeMods(g, v)
		}
	case "oob-data":
		if v, ok := next(); ok {
			applyOOBChar(g, v)
		}
	case "mod-http":
		if v, ok := next(); ok {
			applyHTTPMods(g, v)
		}
	case "methodeol":
		g.MethodEOL = true
	case "tlsrec":
		if v, ok := next(); ok {
			p := parsePartValue(PartSplit, v)
			g.TLSRec = append(g.TLSRec, p)
			g.TLSRecActive = true
		}
	case "no-tlsrec":
		g.TLSRec = nil
		g.TLSRecActive = false
	case "chameleon":
		applyPart(g, PartFake, "-1")
		g.FakeMod |= FakeOrig | FakeRand
		if g.AutoTTLDelta <= 0 {
			g.AutoTTLDelta = 2
			g.AutoTTLMin = 3
			g.AutoTTLMax = 5
			g.TTLSet = true
		}
	case "hostfakesplit":
		v, _ := next()
		parseHostFakeSplit(g, v)
	case "hrr":
		g.HRR = true
	case "no-hrr":
		g.HRR = false
	case "tlsminor":
		if v, ok := next(); ok {
			n, err := strconv.Atoi(strings.TrimSpace(v))
			if err != nil || n < 0 || n > 4 {
				cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректный tlsminor %q", v))
			} else {
				g.TLSMinor = byte(n)
				g.TLSMinorSet = true
			}
		}
	case "udp-fake":
		if v, ok := next(); ok {
			g.UDPFake = clampInt(atoiDefault(v, 4), 1, 16)
		}
	case "def-ttl":
		if v, ok := next(); ok {
			cfg.DefTTL = clampInt(atoiDefault(v, cfg.DefTTL), 1, 255)
		}
	case "wait-send":
		cfg.WaitSend = true
	case "await-int":
		if v, ok := next(); ok {
			cfg.AwaitInt = atoiDefault(v, cfg.AwaitInt)
		}
	case "drop-sack":
		g.DropSack = true
	case "no-drop-sack":
		g.DropSack = false
	case "protect-path":
		if _, ok := next(); ok {
		}
	case "connect-to":
		if _, ok := next(); ok {
		}
	case "rst":
		g.RST = true
	case "comment":
		if v, ok := next(); ok {
			g.Comment = v
		}
	case "cache-merge":
		if _, ok := next(); ok {
		}
	case "rcvbuf":
		if v, ok := next(); ok {
			parseRcvbuf(g, v)
		}
	case "mss":
		if v, ok := next(); ok {
			n := atoiDefault(v, 216)
			g.MSS = clampInt(n, 88, 1460)
		}
	case "wssize":
		v, _ := next()
		parseWSSize(g, v, cfg)
	case "drop-quic":
		g.DropQuic = true
	case "quic-upgrade":
		g.QuicUpgrade = true
	case "udp-pad":
		if v, ok := next(); ok {
			parseUDPPad(g, v)
		}
	case "udp-ttl":
		if v, ok := next(); ok {
			g.UDPTTL = atoiDefault(v, g.UDPTTL)
		}
	case "fake-data2":
		if v, ok := next(); ok {
			if data, ok := loadBlob(v); ok {
				g.FakeData2 = data
			}
		}
	case "udp-fake2":
		if v, ok := next(); ok {
			g.UDPFake2 = atoiDefault(v, 0)
		}
	case "autottl":
		if v, ok := next(); ok {
			parseAutoTTL(g, v)
			g.TTLSet = true
		}
	case "host-cache":
		cfg.HostCache = true
	case "no-host-cache":
		cfg.HostCache = false
	case "host-cache-file":
		if v, ok := next(); ok {
			cfg.HostCache = true
			cfg.HostCacheFile = v
		}
	case "circular":
		g.Circular = true
		cfg.Circular = true
	case "circular-cfg":
		g.Circular = true
		cfg.Circular = true
		if v, ok := next(); ok {
			parseCircularCfg(g, v)
		}
	case "tls-pad":
		if v, ok := next(); ok {
			g.TLSPad = atoiDefault(v, g.TLSPad)
		}
	case "quic-rand":
		g.QuicRand = true
	case "udp-redirect":
		if v, ok := next(); ok {
			addUDPRedirect(cfg, v)
		}
	case "fake-tls", "fake-http", "fake-data-external":
		cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("--%s заменён синтезированным TLS/HTTP-шаблоном", name))
	case "fake-tls-blob", "fake-http-blob":
		cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("--%s заменён синтезированным TLS/HTTP-шаблоном", name))
	default:
		if name == "badsum" || name == "badseq" || name == "seqovl" || name == "tcp-ts" ||
			name == "ip-id" || name == "ip-id-seq" || name == "repeats" || name == "dup" ||
			name == "dup-ttl" || name == "dpi-desync-fooling" || name == "filter-tcp" ||
			name == "filter-udp" || name == "filter-l7" || name == "wf-tcp" || name == "wf-udp" {
			cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("--%s требует raw sockets/root и пропущен", name))
			return
		}
		if !hasInline && name != "" {
			_ = name
		}
		cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("неизвестный флаг --%s", name))
	}
}

func parseHostFakeSplit(g *Group, raw string) {
	g.HostFakeSplit = true
	g.HFSChunks = 2
	for _, part := range strings.Split(raw, ",") {
		p := strings.ToLower(strings.TrimSpace(part))
		switch {
		case p == "disorder":
			g.HFSDisorder = true
		case p == "midsld":
			g.HFSAnchor = 0
		case p == "mid":
			g.HFSAnchor = 1
		case p == "host":
			g.HFSAnchor = 2
		case p == "nofake1":
			g.HFSNoFake1 = true
		case p == "nofake2":
			g.HFSNoFake2 = true
		case strings.HasPrefix(p, "chunks="):
			g.HFSChunks = clampInt(atoiDefault(strings.TrimPrefix(p, "chunks="), 2), 2, 3)
		case strings.HasPrefix(p, "mod="):
			if strings.Contains(p, "disorder") {
				g.HFSDisorder = true
			}
			if strings.Contains(p, "host") {
				g.HFSAnchor = 2
			} else if strings.Contains(p, "mid") && !strings.Contains(p, "midsld") {
				g.HFSAnchor = 1
			}
		case strings.Contains(p, "."):
			g.HFSSNI = normalizeFakeSNI(p)
		}
	}
}

func parseCircularCfg(g *Group, raw string) {
	parts := strings.SplitN(strings.TrimSpace(raw), ":", 2)
	g.CircularFails = clampInt(atoiDefault(parts[0], 3), 1, 10)
	if len(parts) > 1 {
		g.CircularCdSecs = clampInt(atoiDefault(parts[1], 90), 10, 3600)
	}
}

func parseWSSize(g *Group, raw string, cfg *Config) {
	g.WSSize = true
	if g.WSSizeRestore <= 0 {
		g.WSSizeRestore = 2097152
	}
	clean := strings.TrimSpace(raw)
	if clean == "" {
		return
	}
	if a, b, ok := strings.Cut(clean, ":"); ok {
		clamp := atoiDefault(a, 0)
		restore := atoiDefault(b, 0)
		if clamp > 0 && clamp <= 30 && restore <= 32 {
			g.WSSizeClamp = 1024
			g.WSSizeRestore = 2097152
			cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("--wssize %s адаптирован к --wssize 1024:2097152", clean))
			return
		}
		g.WSSizeClamp = clampInt(clamp, 512, 65536)
		if restore >= 65536 {
			g.WSSizeRestore = clampInt(restore, 65536, 16777216)
		} else {
			g.WSSizeRestore = 2097152
		}
		return
	}
	clamp := atoiDefault(clean, 0)
	if clamp > 0 && clamp <= 30 {
		g.WSSizeClamp = 1024
		g.WSSizeRestore = 2097152
		cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("--wssize %s адаптирован к --wssize 1024:2097152", clean))
		return
	}
	g.WSSizeClamp = clampInt(clamp, 512, 65536)
	g.WSSizeRestore = 2097152
}

func normalizeFakeSNI(v string) string {
	trimmed := strings.TrimSpace(v)
	if strings.EqualFold(trimmed, "{sni}") {
		return "www.google.com"
	}
	return trimmed
}
