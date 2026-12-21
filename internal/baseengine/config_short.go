package baseengine

import (
	"fmt"
	"strconv"
	"strings"
)

func applyShortOption(cfg *Config, g *Group, flag byte, v string) {
	switch flag {
	case 'i':
		cfg.ListenIP = v
	case 'p':
		cfg.ListenPort = atoiDefault(v, cfg.ListenPort)
	case 'c':
		cfg.MaxOpen = atoiDefault(v, cfg.MaxOpen)
	case 'b':
		cfg.BufSize = atoiDefault(v, cfg.BufSize)
	case 'x':
		cfg.Debug = atoiDefault(v, 0)
	case 'T':
		parseTimeout(v, cfg, false)
	case 'W':
		parseTimeout(v, cfg, true)
	case 'K':
		applyProto(g, v)
	case 'H':
		g.Hosts = append(g.Hosts, parseHosts(v)...)
	case 'V':
		applyPortFilters(g, v)
	case 'R':
		parseRounds(g, v)
	case 's':
		applyPart(g, PartSplit, v)
	case 'd':
		applyPart(g, PartDisorder, v)
	case 'o':
		applyPart(g, PartOOB, v)
	case 'q':
		applyPart(g, PartDisOOB, v)
	case 'f':
		applyPart(g, PartFake, v)
	case 'n':
		if strings.TrimSpace(v) != "" {
			g.FakeSNI = append(g.FakeSNI, normalizeFakeSNI(v))
		}
	case 't':
		g.TTL = clampInt(atoiDefault(v, g.TTL), 1, 16)
		g.TTLSet = true
	case 'O':
		g.FakeOffset = parsePartValue(PartNone, v)
	case 'l':
		if data, ok := loadBlob(v); ok {
			g.FakeData = data
		}
	case 'Q':
		applyFakeMods(g, v)
	case 'e':
		applyOOBChar(g, v)
	case 'M':
		applyHTTPMods(g, v)
	case 'r':
		g.TLSRec = append(g.TLSRec, parsePartValue(PartSplit, v))
		g.TLSRecActive = true
	case 'm':
		n, err := strconv.Atoi(strings.TrimSpace(v))
		if err != nil || n < 0 || n > 4 {
			cfg.Warnings = append(cfg.Warnings, fmt.Sprintf("некорректный tlsminor %q", v))
			return
		}
		g.TLSMinor = byte(n)
		g.TLSMinorSet = true
	case 'a':
		g.UDPFake = clampInt(atoiDefault(v, 4), 1, 16)
	case 'g':
		cfg.DefTTL = clampInt(atoiDefault(v, cfg.DefTTL), 1, 255)
	case 'u':
		cfg.CacheTTL = atoiDefault(v, cfg.CacheTTL)
	case 'j', 'y', 'C', 'B', 'P':
	case 'I':
		cfg.BindIP = v
	case 'z':
		cfg.AwaitInt = atoiDefault(v, cfg.AwaitInt)
	case 'L':
		applyAutoMode(g, v)
	}
}
