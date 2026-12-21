package baseengine

import (
	"encoding/base64"
	"strings"
)

type ProtoInfo struct {
	Type      int
	HostPos   int
	HostLen   int
	SLDPos    int
	SLDLen    int
	HeaderEnd int
	Init      bool
}

var defaultFakeTLS = decodeFakeTLS()

func decodeFakeTLS() []byte {
	raw, err := base64.StdEncoding.DecodeString(DefaultFakeTLS)
	if err != nil {
		return []byte{0x16, 0x03, 0x01}
	}
	out := make([]byte, 517)
	copy(out, raw)
	return out
}

func tlsU16(b []byte, off int) uint16 {
	if off < 0 || off+2 > len(b) {
		return 0
	}
	return uint16(b[off])<<8 | uint16(b[off+1])
}

func putU16(b []byte, off int, v uint16) {
	if off < 0 || off+2 > len(b) {
		return
	}
	b[off] = byte(v >> 8)
	b[off+1] = byte(v)
}

func isTLSClientHello(b []byte) bool {
	return len(b) > 5 && b[0] == 0x16 && b[1] == 0x03 && b[5] == 0x01
}

func isTLSServerHello(b []byte) bool {
	return len(b) > 5 && b[0] == 0x16 && b[1] == 0x03 && b[5] == 0x02
}

func isHTTPRequest(b []byte) bool {
	for len(b) > 0 && (b[0] == '\r' || b[0] == '\n') {
		b = b[1:]
	}
	if len(b) < 16 {
		return false
	}
	if b[0] < 'C' || b[0] > 'T' {
		return false
	}
	methods := []string{"HEAD", "GET", "POST", "PUT", "DELETE", "OPTIONS", "CONNECT", "TRACE", "PATCH"}
	for _, m := range methods {
		if len(b) >= len(m) && string(b[:len(m)]) == m {
			return true
		}
	}
	return false
}

func findExtBlock(data []byte) int {
	if len(data) < 44 {
		return 0
	}
	sidLen := int(data[43])
	if len(data) < 44+sidLen+2 {
		return 0
	}
	cipLen := int(tlsU16(data, 44+sidLen))
	compOff := 44 + sidLen + 2 + cipLen
	if compOff >= len(data) {
		return 0
	}
	compLen := int(data[compOff])
	skip := compOff + 1 + compLen
	if skip+2 > len(data) {
		return 0
	}
	return skip
}

func findTLSExtOffset(extType uint16, data []byte, skip int) int {
	if skip <= 0 || len(data) <= skip+2 {
		return 0
	}
	extLen := int(tlsU16(data, skip))
	skip += 2
	size := len(data)
	if extLen < size-skip {
		size = extLen + skip
	}
	for skip+4 <= size {
		typ := tlsU16(data, skip)
		ln := int(tlsU16(data, skip+2))
		if skip+4+ln > size {
			return 0
		}
		if typ == extType {
			return skip
		}
		skip += 4 + ln
	}
	return 0
}

func parseTLSHost(data []byte) (int, int) {
	if !isTLSClientHello(data) {
		return 0, 0
	}
	skip := findExtBlock(data)
	if skip == 0 {
		return 0, 0
	}
	sniOff := findTLSExtOffset(0x0000, data, skip)
	if sniOff == 0 || sniOff+9 > len(data) {
		return 0, 0
	}
	ln := int(tlsU16(data, sniOff+7))
	if ln == 0 || sniOff+9+ln > len(data) {
		return 0, 0
	}
	return sniOff + 9, ln
}

func parseHTTPHost(data []byte) (int, int) {
	if !isHTTPRequest(data) {
		return 0, 0
	}
	lower := strings.ToLower(string(data))
	idx := strings.Index(lower, "\nhost:")
	if idx < 0 {
		return 0, 0
	}
	start := idx + len("\nhost:")
	for start < len(data) && data[start] == ' ' {
		start++
	}
	lineEnd := start
	for lineEnd < len(data) && data[lineEnd] != '\n' {
		lineEnd++
	}
	for lineEnd > start && (data[lineEnd-1] == ' ' || data[lineEnd-1] == '\r' || data[lineEnd-1] == '\t') {
		lineEnd--
	}
	hostEnd := lineEnd
	colon := -1
	for i := lineEnd - 1; i >= start; i-- {
		if data[i] == ':' {
			colon = i
			break
		}
		if data[i] < '0' || data[i] > '9' {
			break
		}
	}
	if colon >= 0 {
		hostEnd = colon
	}
	if start < len(data) && data[start] == '[' {
		closeIdx := -1
		for i := start; i < hostEnd; i++ {
			if data[i] == ']' && i+1 == hostEnd {
				closeIdx = i
				break
			}
		}
		if closeIdx > start {
			start++
			hostEnd = closeIdx
		}
	}
	if hostEnd <= start {
		return 0, 0
	}
	return start, hostEnd - start
}

func isIPv4Literal(s string) bool {
	dots := 0
	for i := 0; i < len(s); i++ {
		c := s[i]
		if c == '.' {
			dots++
		} else if c < '0' || c > '9' {
			return false
		}
	}
	return dots == 3
}

func isCommon2LD(s string) bool {
	switch s {
	case "co", "com", "org", "net", "gov", "edu", "ac", "pp", "spb", "msk", "mil", "ne", "or", "go":
		return true
	}
	return false
}

func findSLD(host []byte) (int, int) {
	if len(host) == 0 || isIPv4Literal(string(host)) {
		return 0, len(host)
	}
	end := len(host)
	for end > 0 && host[end-1] == '.' {
		end--
	}
	lastDot := -1
	for i := end - 1; i >= 0; i-- {
		if host[i] == '.' {
			lastDot = i
			break
		}
	}
	if lastDot <= 0 {
		return 0, len(host)
	}
	prevDot := -1
	for i := lastDot - 1; i >= 0; i-- {
		if host[i] == '.' {
			prevDot = i
			break
		}
	}
	tldLen := end - (lastDot + 1)
	segStart := 0
	if prevDot >= 0 {
		segStart = prevDot + 1
	}
	segLen := lastDot - segStart
	if tldLen == 2 && prevDot > 0 && isCommon2LD(string(host[segStart:lastDot])) {
		lastDot = prevDot
		prevDot = -1
		for i := lastDot - 1; i >= 0; i-- {
			if host[i] == '.' {
				prevDot = i
				break
			}
		}
		segStart = 0
		if prevDot >= 0 {
			segStart = prevDot + 1
		}
		segLen = lastDot - segStart
	}
	if segLen > 0 {
		return segStart, segLen
	}
	return 0, len(host)
}
