package baseengine

import (
	"net"
	"net/netip"
	"os"
	"strconv"
	"strings"
)

func parsePartValue(mode int, v string) Part {
	raw := strings.TrimSpace(v)
	lower := strings.ToLower(raw)
	symbols := []struct {
		name  string
		flags int
		base  int64
	}{
		{"midsld", OffsetSNI | OffsetMidSLD, 0},
		{"endsld", OffsetSNI | OffsetEnd, -4},
		{"endhost", OffsetSNI | OffsetEnd, 0},
		{"sniext", OffsetSNI, 1},
		{"host", OffsetSNI, 0},
	}
	for _, sym := range symbols {
		if lower == sym.name {
			return Part{Mode: mode, Pos: sym.base, Flag: sym.flags}
		}
		if strings.HasPrefix(lower, sym.name+"+") || strings.HasPrefix(lower, sym.name+"-") {
			if delta, err := strconv.ParseInt(lower[len(sym.name):], 10, 64); err == nil {
				return Part{Mode: mode, Pos: sym.base + delta, Flag: sym.flags}
			}
		}
	}
	p := Part{Mode: mode}
	base := raw
	flags := ""
	if idx := strings.IndexByte(raw, '+'); idx >= 0 {
		base = raw[:idx]
		flags = strings.ToLower(raw[idx+1:])
	}
	segments := strings.Split(base, ":")
	if len(segments) > 0 {
		p.Pos, _ = strconv.ParseInt(strings.TrimSpace(segments[0]), 10, 64)
	}
	if len(segments) > 1 && strings.TrimSpace(segments[1]) != "" {
		p.Repeat = clampInt(atoiDefault(strings.TrimSpace(segments[1]), 0), 1, 16)
	}
	if len(segments) > 2 && strings.TrimSpace(segments[2]) != "" {
		p.Stride = clampInt(atoiDefault(strings.TrimSpace(segments[2]), 0), 0, 1024)
	}
	if flags == "" {
		if p.Pos < 0 {
			p.Flag = OffsetEnd
		}
		return p
	}
	switch flags {
	case "sm", "sl", "m", "midsld", "hm":
		p.Flag = OffsetSNI | OffsetMidSLD
	case "sd":
		p.Flag = OffsetSNI | OffsetSLDStart
	case "nm":
		p.Flag = OffsetPacketMid
	case "se", "e", "endhost":
		p.Flag = OffsetSNI | OffsetEnd
	case "s", "host":
		p.Flag = OffsetSNI
	case "h":
		p.Flag = OffsetHost
	case "he":
		p.Flag = OffsetHost | OffsetHeaderEnd
	case "n":
		p.Flag = OffsetEnd
	default:
		switch {
		case strings.Contains(flags, "nm"):
			p.Flag = OffsetPacketMid
		case strings.Contains(flags, "sl") || strings.Contains(flags, "sm") || strings.Contains(flags, "hm"):
			p.Flag = OffsetSNI | OffsetMidSLD
		case strings.Contains(flags, "sd"):
			p.Flag = OffsetSNI | OffsetSLDStart
		case strings.Contains(flags, "se"):
			p.Flag = OffsetSNI | OffsetEnd
		case strings.Contains(flags, "he"):
			p.Flag = OffsetHost | OffsetHeaderEnd
		case strings.Contains(flags, "h"):
			p.Flag = OffsetHost
		case strings.Contains(flags, "s"):
			p.Flag = OffsetSNI
		case strings.Contains(flags, "m"):
			p.Flag = OffsetSNI | OffsetMidSLD
		case strings.Contains(flags, "e"):
			p.Flag = OffsetSNI | OffsetEnd
		case strings.Contains(flags, "n"):
			p.Flag = OffsetEnd
		}
	}
	return p
}

func parseTimeout(v string, cfg *Config, tls bool) {
	parts := strings.Split(strings.TrimSpace(v), ":")
	if len(parts) == 0 {
		return
	}
	sec, err := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
	if err != nil || sec < 0 {
		return
	}
	ms := int(sec * 1000)
	limA := 0
	limB := 0
	if len(parts) > 1 && strings.TrimSpace(parts[1]) != "" {
		limA = atoiDefault(strings.TrimSpace(parts[1]), 0)
	}
	if len(parts) > 2 && strings.TrimSpace(parts[2]) != "" {
		limB = atoiDefault(strings.TrimSpace(parts[2]), 0)
	}
	if tls {
		cfg.TLSTimeoutMS = clampInt(ms, 300, 15000)
		cfg.TLSToCountLim = limA
		cfg.TLSToBytesLim = limB
	} else {
		cfg.TimeoutMS = clampInt(ms, 300, 15000)
		cfg.TCPToBytesLim = limA
	}
}

func parseRcvbuf(g *Group, v string) {
	parts := strings.Split(strings.TrimSpace(v), ":")
	initVal := atoiDefault(strings.TrimSpace(parts[0]), 0)
	if initVal > 0 {
		g.Rcvbuf = clampInt(initVal, 256, 1048576)
	}
	if len(parts) > 1 {
		g.RcvbufRestore = clampInt(atoiDefault(strings.TrimSpace(parts[1]), 262144), 65536, 4194304)
	} else {
		g.RcvbufRestore = 262144
	}
}

func parseUDPPad(g *Group, v string) {
	parts := strings.Split(strings.TrimSpace(v), ":")
	g.UDPPadInc = atoiDefault(strings.TrimSpace(parts[0]), 0)
	if len(parts) > 1 {
		g.UDPPadMin = atoiDefault(strings.TrimSpace(parts[1]), 0)
	}
	if len(parts) > 2 {
		g.UDPPadMax = atoiDefault(strings.TrimSpace(parts[2]), 0)
	}
}

func parseAutoTTL(g *Group, v string) {
	rest := strings.TrimSpace(v)
	if rest == "" {
		g.AutoTTLDelta = 2
		g.AutoTTLMin = 3
		g.AutoTTLMax = 5
		return
	}
	if idx := strings.IndexByte(rest, ':'); idx >= 0 {
		g.AutoTTLDelta = clampInt(atoiDefault(rest[:idx], 2), 1, 8)
		rng := rest[idx+1:]
		if dash := strings.IndexByte(rng, '-'); dash >= 0 {
			g.AutoTTLMin = clampInt(atoiDefault(rng[:dash], 3), 1, 12)
			g.AutoTTLMax = clampInt(atoiDefault(rng[dash+1:], 5), g.AutoTTLMin, 16)
		} else {
			n := clampInt(atoiDefault(rng, 5), 1, 16)
			g.AutoTTLMin = 2
			g.AutoTTLMax = n
		}
	} else {
		g.AutoTTLDelta = clampInt(atoiDefault(rest, 2), 1, 8)
		g.AutoTTLMin = 2
		g.AutoTTLMax = 5
	}
}

func parseHosts(v string) []string {
	var data []byte
	if strings.HasPrefix(v, ":") {
		data = []byte(v[1:])
	} else if b, err := os.ReadFile(v); err == nil {
		data = b
	} else {
		data = []byte(v)
	}
	var out []string
	for _, field := range strings.FieldsFunc(string(data), func(r rune) bool {
		return r == ' ' || r == '\t' || r == '\n' || r == '\r' || r == ',' || r == ';'
	}) {
		host := strings.ToLower(strings.TrimSpace(field))
		host = strings.TrimPrefix(host, "^")
		host = strings.TrimPrefix(host, "*.")
		host = strings.TrimSuffix(host, ".")
		if host == "" {
			continue
		}
		valid := true
		for i := 0; i < len(host); i++ {
			c := host[i]
			if !((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.') {
				valid = false
				break
			}
		}
		if valid && hostMatchesBase(host) {
			out = append(out, host)
		}
	}
	return out
}

func hostMatchesBase(host string) bool {
	return len(host) > 0 && !strings.HasPrefix(host, ".") && !strings.Contains(host, "..")
}

func loadBlob(v string) ([]byte, bool) {
	if strings.HasPrefix(v, ":") {
		return []byte(v[1:]), true
	}
	b, err := os.ReadFile(v)
	if err != nil {
		return nil, false
	}
	return b, true
}

func takeIPFlag(args []string, idx *int, tok, name string) netip.Addr {
	val := ""
	if strings.HasPrefix(tok, name+"=") {
		val = strings.TrimPrefix(tok, name+"=")
	} else if *idx+1 < len(args) {
		*idx++
		val = args[*idx]
	}
	addr, err := netip.ParseAddr(strings.TrimSpace(val))
	if err != nil {
		return netip.Addr{}
	}
	return addr.Unmap()
}

func splitList(v string) []string {
	var out []string
	for _, p := range strings.Split(v, ",") {
		p = strings.TrimSpace(p)
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

func addUDPRedirect(cfg *Config, v string) {
	parts := strings.SplitN(v, "=", 2)
	if len(parts) != 2 {
		return
	}
	from, ok := normalizeHostPort(parts[0], 53)
	if !ok {
		return
	}
	to, ok := normalizeHostPort(parts[1], 53)
	if !ok {
		return
	}
	cfg.UDPRedirect[from] = to
}

func normalizeHostPort(v string, defaultPort uint16) (string, bool) {
	host, portStr, err := net.SplitHostPort(strings.TrimSpace(v))
	if err != nil {
		host = strings.TrimSpace(v)
		portStr = strconv.Itoa(int(defaultPort))
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return "", false
	}
	addr, err := netip.ParseAddr(strings.Trim(host, "[]"))
	if err != nil {
		return "", false
	}
	return netip.AddrPortFrom(addr.Unmap(), uint16(port)).String(), true
}

func atoiDefault(v string, def int) int {
	n, err := strconv.Atoi(strings.TrimSpace(v))
	if err != nil {
		return def
	}
	return n
}
