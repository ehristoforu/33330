package baseengine

import (
	"bytes"
	"errors"
	"net"
	"strings"
)

type TSPUBlockKind string

const (
	BlockNone         TSPUBlockKind = "clean"
	BlockSNIReset     TSPUBlockKind = "sni_rst"
	BlockSNIZeroEOF   TSPUBlockKind = "zero_eof"
	BlockSNIBlackhole TSPUBlockKind = "sni_blackhole"
	BlockTLSAlert     TSPUBlockKind = "tls_alert"
	BlockHTTPRedirect TSPUBlockKind = "http_redirect"
	BlockThrottle16KB TSPUBlockKind = "16kb_shaper"
	BlockHardBlock    TSPUBlockKind = "hard_block"
	BlockOffline      TSPUBlockKind = "offline"
)

type TSPUProfile struct {
	BlockKind   TSPUBlockKind
	MeasuredTTL int
	SafeTTL     int
	PQTLSOk     bool
	Shaper16KB  bool
	CleanSplit  bool
	DisorderOK  bool
	FakeOK      bool
	OobOK       bool
	IsMobile    bool
}

type ProbeSample struct {
	Reply       []byte
	Err         error
	RxBytes     int
	TotalMS     int
	HandshakeMS int
}

func ClassifyBlock(sample ProbeSample) TSPUBlockKind {
	if sample.Err != nil {
		msg := strings.ToLower(sample.Err.Error())
		if strings.Contains(msg, "no route") || strings.Contains(msg, "network is unreachable") || strings.Contains(msg, "offline") {
			return BlockOffline
		}
		var ne net.Error
		if errors.As(sample.Err, &ne) && ne.Timeout() {
			return BlockSNIBlackhole
		}
		if strings.Contains(msg, "reset by peer") || strings.Contains(msg, "connection reset") {
			return BlockSNIReset
		}
		if sample.RxBytes == 0 {
			return BlockSNIZeroEOF
		}
		return BlockHardBlock
	}
	if len(sample.Reply) == 0 {
		if sample.RxBytes == 0 {
			return BlockSNIZeroEOF
		}
		return BlockSNIBlackhole
	}
	if sample.Reply[0] == 0x15 {
		return BlockTLSAlert
	}
	if bytes.HasPrefix(sample.Reply, []byte("HTTP/1.")) {
		code := parseHTTPStatusCode(sample.Reply)
		if code == 301 || code == 302 || code == 307 || code == 403 || code == 451 {
			return BlockHTTPRedirect
		}
	}
	if sample.RxBytes > 0 && sample.RxBytes <= 16384 && sample.TotalMS > 0 {
		rate := sample.RxBytes * 1000 / sample.TotalMS
		if rate > 0 && rate < 32 {
			return BlockThrottle16KB
		}
	}
	return BlockNone
}

func SafeTTLCap(measured int, mobile bool) int {
	switch {
	case measured >= 118 && measured <= 128:
		return 4
	case measured >= 65 && measured <= 117:
		return 5
	case measured > 0 && measured <= 64:
		if 64-measured <= 8 {
			return 4
		}
		return 5
	case mobile:
		return 4
	default:
		return 5
	}
}

func SynthesizeCascade(p TSPUProfile) string {
	ttl := p.SafeTTL
	if ttl <= 0 {
		ttl = SafeTTLCap(p.MeasuredTTL, p.IsMobile)
	}
	prefix := "--split 1+s --disorder 1"
	if p.BlockKind == BlockSNIReset || p.BlockKind == BlockSNIZeroEOF {
		prefix = "--split 1+s --disorder 1 --fake -1 --ttl " + itoaSmall(ttl)
	} else if p.BlockKind == BlockTLSAlert {
		prefix = "--split 2+s --disorder 1 --tlsrec 1+s"
	}
	if p.CleanSplit && p.BlockKind == BlockNone {
		prefix = "--split 1+s"
	}
	if p.DisorderOK && !p.CleanSplit {
		prefix = "--disorder 1"
	}
	if p.FakeOK && !p.DisorderOK && !p.CleanSplit {
		prefix = "--fake -1 --ttl " + itoaSmall(ttl)
	}
	if p.OobOK && !p.DisorderOK && !p.CleanSplit && !p.FakeOK {
		prefix = "--oob 1 --disorder 1"
	}
	if p.Shaper16KB {
		prefix += " --wssize 1:1200 --drop-sack"
	}
	if p.PQTLSOk {
		prefix += " --tls-minor 3"
	}
	trigger := "t,r,s"
	if p.CleanSplit && p.BlockKind == BlockNone {
		trigger = "r,s"
	}
	return prefix + " --auto " + trigger
}

func itoaSmall(n int) string {
	if n <= 0 {
		return "4"
	}
	if n > 16 {
		n = 16
	}
	if n < 10 {
		return string([]byte{byte('0' + n)})
	}
	return string([]byte{byte('0' + n/10), byte('0' + n%10)})
}
