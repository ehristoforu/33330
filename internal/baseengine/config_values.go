package baseengine

import (
	"strconv"
	"strings"
)

func applyProto(g *Group, v string) {
	for _, tok := range strings.FieldsFunc(strings.ToLower(v), func(r rune) bool {
		return r == ',' || r == '|' || r == '+' || r == ' ' || r == '\t'
	}) {
		tok = strings.TrimSpace(tok)
		if tok == "" {
			continue
		}
		switch tok {
		case "tls", "https", "tls_client_hello":
			g.Proto |= ProtoTCP | ProtoHTTPS
			continue
		case "http", "http_req":
			g.Proto |= ProtoTCP | ProtoHTTP
			continue
		case "quic", "quic_initial":
			g.Proto |= ProtoUDP | ProtoQUIC
			continue
		case "discord", "stun", "dtls":
			g.Proto |= ProtoUDP | ProtoDiscord
			continue
		case "udp", "wg", "wireguard":
			g.Proto |= ProtoUDP
			continue
		case "ipv4":
			g.Proto |= ProtoIPv4
			continue
		}
		for _, ch := range tok {
			switch ch {
			case 't':
				g.Proto |= ProtoTCP | ProtoHTTPS
			case 'h':
				g.Proto |= ProtoTCP | ProtoHTTP
			case 'u':
				g.Proto |= ProtoUDP
			case 'i':
				g.Proto |= ProtoIPv4
			case 'q':
				g.Proto |= ProtoUDP | ProtoQUIC
			case 'd':
				g.Proto |= ProtoUDP | ProtoDiscord
			case 's', 'w', 'l':
				g.Proto |= ProtoUDP
			}
		}
	}
}

func applyPortRange(g *Group, v string) {
	applyPortFilters(g, v)
}

func applyPortFilters(g *Group, raw string) {
	parts := strings.FieldsFunc(raw, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\t'
	})
	var ports []uint16
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		if from, to, ok := parsePortRange(p); ok {
			if from == to {
				ports = append(ports, from)
				continue
			}
			limit := from + 15
			if to > limit {
				to = limit
			}
			for port := from; port <= to; port++ {
				ports = append(ports, port)
			}
			continue
		}
	}
	if len(ports) == 0 {
		return
	}
	if len(ports) == 1 {
		g.PortFrom = ports[0]
		g.PortTo = ports[0]
		return
	}
	seen := make(map[uint16]bool, len(g.Ports))
	for _, existing := range g.Ports {
		seen[existing] = true
	}
	for _, port := range ports {
		if !seen[port] {
			seen[port] = true
			g.Ports = append(g.Ports, port)
		}
	}
}

func parsePortRange(v string) (uint16, uint16, bool) {
	parts := strings.SplitN(strings.TrimSpace(v), "-", 2)
	a, err := strconv.Atoi(strings.TrimSpace(parts[0]))
	if err != nil || a <= 0 || a > 65535 {
		return 0, 0, false
	}
	b := a
	if len(parts) == 2 {
		n, err := strconv.Atoi(strings.TrimSpace(parts[1]))
		if err != nil || n <= 0 || n > 65535 {
			return 0, 0, false
		}
		b = n
	}
	if a > b {
		a, b = b, a
	}
	return uint16(a), uint16(b), true
}

func parseRounds(g *Group, v string) {
	parts := strings.SplitN(strings.TrimSpace(v), "-", 2)
	a := atoiDefault(parts[0], 0)
	b := a
	if len(parts) == 2 {
		b = atoiDefault(parts[1], a)
	}
	g.Rounds[0] = a
	g.Rounds[1] = b
}

func applyAutoMode(g *Group, v string) {
	for _, ch := range strings.Split(v, ",") {
		switch strings.TrimSpace(ch) {
		case "o":
			g.AutoLevel |= AutoOnReconn
		case "s", "swop", "swap":
			g.AutoLevel |= AutoSort
			g.Promote = true
		case "n":
			g.AutoLevel |= AutoNoReconn
		}
	}
}

func applyFakeMods(g *Group, v string) {
	for _, item := range strings.Split(v, ",") {
		item = strings.ToLower(strings.TrimSpace(item))
		if item == "" {
			continue
		}
		if strings.HasPrefix(item, "sni=") {
			if sni := normalizeFakeSNI(strings.TrimPrefix(item, "sni=")); sni != "" {
				g.FakeSNI = append(g.FakeSNI, sni)
			}
			continue
		}
		switch item {
		case "r", "rand", "rnd":
			g.FakeMod |= FakeRand
		case "o", "orig":
			g.FakeMod |= FakeOrig
		case "d", "dupsid":
			g.FakeMod |= FakeDupSID
		case "h", "hostfake":
			g.FakeMod |= FakeOrig | FakeHostFake
		case "g", "grease":
			g.FakeMod |= FakeGrease
		case "p", "padencap":
			g.FakeMod |= FakeOrig | FakePadEncap
		case "rndsni":
			g.FakeMod |= FakeRndSNI
		case "randext":
			g.FakeMod |= FakeRandExt
		case "none":
			g.FakeMod &^= FakeOrig | FakeRand
		default:
			if strings.HasPrefix(item, "m=") || strings.HasPrefix(item, "msize=") {
				val := strings.TrimPrefix(strings.TrimPrefix(item, "m="), "msize=")
				g.FakeTLSSize = atoiDefault(val, g.FakeTLSSize)
				continue
			}
			if len(item) > 1 && strings.Trim(item, "ordhgp") == "" {
				for _, ch := range item {
					switch ch {
					case 'o', 'h':
						g.FakeMod |= FakeOrig
					case 'r':
						g.FakeMod |= FakeRand
					case 'd':
						g.FakeMod |= FakeDupSID
					case 'g':
						g.FakeMod |= FakeGrease
					case 'p':
						g.FakeMod |= FakeOrig | FakePadEncap
					}
				}
			}
		}
	}
}

func applyHTTPMods(g *Group, v string) {
	for _, tok := range strings.FieldsFunc(strings.ToLower(v), func(r rune) bool {
		return r == ',' || r == '|' || r == '+' || r == ' '
	}) {
		switch strings.TrimSpace(tok) {
		case "h", "hostcase":
			g.ModHTTP |= HTTPHostMix
		case "d", "domcase":
			g.ModHTTP |= HTTPDomain
		case "r", "methodspace":
			g.ModHTTP |= HTTPRMMix
		case "e", "unixeol":
			g.ModHTTP |= HTTPUnixEOL
		case "methodeol":
			g.MethodEOL = true
		}
	}
}

func applyOOBChar(g *Group, v string) {
	s := strings.TrimSpace(v)
	if s == "" {
		g.OOBChar = '!'
		return
	}
	lower := strings.ToLower(s)
	if strings.HasPrefix(lower, "0x") || strings.HasPrefix(lower, "\\x") {
		if n, err := strconv.ParseUint(lower[2:], 16, 8); err == nil {
			g.OOBChar = byte(n)
			return
		}
	}
	switch s {
	case "\\0":
		g.OOBChar = 0
	case "\\n":
		g.OOBChar = '\n'
	case "\\r":
		g.OOBChar = '\r'
	case "\\t":
		g.OOBChar = '\t'
	default:
		g.OOBChar = s[0]
	}
}

func applyPart(g *Group, mode int, v string) {
	p := parsePartValue(mode, v)
	g.Parts = append(g.Parts, p)
}
