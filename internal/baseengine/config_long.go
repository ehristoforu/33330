package baseengine

import (
	"fmt"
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
