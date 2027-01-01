package baseengine

import (
	"bytes"
	"crypto/rand"
	mathrand "math/rand/v2"
	"strings"
)

func randomInt(n int) int {
	if n <= 0 {
		return 0
	}
	return mathrand.IntN(n)
}

func randomBytes(buf []byte) {
	if len(buf) == 0 {
		return
	}
	if _, err := rand.Read(buf); err != nil {
		for i := range buf {
			buf[i] = byte(randomInt(256))
		}
	}
}

func applyTransforms(original []byte, g *Group, info *ProtoInfo) []byte {
	buf := append([]byte(nil), original...)
	if len(buf) == 0 {
		return buf
	}
	if isHTTPRequest(buf) && (g.ModHTTP != 0 || g.MethodEOL) {
		buf = modHTTPInPlace(buf, g.ModHTTP, g.MethodEOL)
	}
	if g.TLSMinorSet && isTLSClientHello(buf) {
		buf[2] = g.TLSMinor
	}
	if len(g.TLSRec) > 0 && isTLSClientHello(buf) {
		info.Init = false
		analyze(buf, info)
		buf = splitTLSRecords(buf, g.TLSRec, info)
	}
	info.Init = false
	analyze(buf, info)
	return buf
}

func modHTTPInPlace(src []byte, mode int, methodEOL bool) []byte {
	buf := append([]byte(nil), src...)
	hostPos, hostLen := parseHTTPHost(buf)
	if hostLen == 0 {
		return buf
	}
	lineStart := hostPos
	for lineStart > 0 && buf[lineStart-1] != '\n' {
		lineStart--
	}
	if (mode&HTTPHostMix != 0) && lineStart+4 <= len(buf) && strings.EqualFold(string(buf[lineStart:lineStart+4]), "host") {
		copy(buf[lineStart:lineStart+4], []byte("hOsT"))
	}
	if mode&HTTPDomain != 0 {
		for i := 0; i < hostLen && hostPos+i < len(buf); i++ {
			c := buf[hostPos+i]
			if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') {
				if i%2 == 0 {
					buf[hostPos+i] = lowerASCII(c)
				} else {
					buf[hostPos+i] = upperASCII(c)
				}
			}
		}
	}
	if mode&HTTPRMMix != 0 {
		if sp := bytes.IndexByte(buf, ' '); sp >= 0 {
			out := make([]byte, len(buf)+1)
			copy(out, buf[:sp+1])
			copy(out[sp+1:], buf[sp:])
			buf = out
		}
	}
	unixEOL := mode&HTTPUnixEOL != 0
	if unixEOL {
		hdrEnd := httpHeaderEnd(buf)
		if hdrEnd > len(buf) {
			hdrEnd = len(buf)
		}
		out := make([]byte, 0, len(buf))
		for i := 0; i < hdrEnd; i++ {
			if i+1 < hdrEnd && buf[i] == '\r' && buf[i+1] == '\n' {
				out = append(out, '\n')
				i++
				continue
			}
			out = append(out, buf[i])
		}
		out = append(out, buf[hdrEnd:]...)
		buf = out
	}
	if methodEOL {
		prefix := []byte("\r\n")
		if unixEOL {
			prefix = []byte("\n")
		}
		out := make([]byte, 0, len(buf)+len(prefix))
		out = append(out, prefix...)
		out = append(out, buf...)
		buf = out
	}
	return buf
}

func lowerASCII(b byte) byte {
	if b >= 'A' && b <= 'Z' {
		return b + 32
	}
	return b
}

func upperASCII(b byte) byte {
	if b >= 'a' && b <= 'z' {
		return b - 32
	}
	return b
}
