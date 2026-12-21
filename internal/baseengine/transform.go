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

func splitTLSRecords(buf []byte, parts []Part, info *ProtoInfo) []byte {
	lp := 0
	rc := 0
	for _, p := range parts {
		count := p.Repeat
		if count <= 0 {
			count = 1
		}
		for occ := 0; occ < count; occ++ {
			var pos int64
			if p.Flag == 0 {
				pos = int64(rc * 5)
			}
			nEff := len(buf)
			if p.Flag == 0 {
				nEff -= rc * 5
			}
			if nEff < 0 {
				return buf
			}
			off := genOffset(p, buf, nEff, lp, info)
			if off < 0 {
				return buf
			}
			pos += off
			if p.Pos < 0 || p.Flag != 0 {
				pos -= 5
			}
			pos += int64(p.Stride * occ)
			if pos < int64(lp) {
				return buf
			}
			next, ok := insertTLSRecord(buf, lp, int(pos)-lp, info)
			if !ok {
				return buf
			}
			buf = next
			lp = int(pos) + 5
			rc++
		}
	}
	return buf
}

func insertTLSRecord(buf []byte, base int, rel int, info *ProtoInfo) ([]byte, bool) {
	n := len(buf) - base
	if n < 3 || rel < 0 || rel+5 > n {
		return buf, false
	}
	rLen := int(tlsU16(buf, base+3))
	if rLen < rel {
		return buf, true
	}
	ins := base + 5 + rel
	out := make([]byte, len(buf)+5)
	copy(out, buf[:ins])
	copy(out[ins+5:], buf[ins:])
	copy(out[ins:ins+3], buf[base:base+3])
	putU16(out, base+3, uint16(rel))
	putU16(out, ins+3, uint16(rLen-rel))
	if info.Init && info.HostPos > 0 {
		if ins <= info.HostPos {
			info.HostPos += 5
			info.SLDPos += 5
		} else if ins <= info.SLDPos {
			info.SLDPos += 5
			info.HostLen += 5
		} else if ins < info.SLDPos+info.SLDLen {
			info.SLDLen += 5
			info.HostLen += 5
		} else if ins < info.HostPos+info.HostLen {
			info.HostLen += 5
		}
	}
	return out, true
}

func padTLSClientHello(buf []byte, target int) []byte {
	if target <= len(buf) || target > 16000 || !isTLSClientHello(buf) {
		return buf
	}
	recLen := int(tlsU16(buf, 3))
	if recLen+5 != len(buf) {
		return buf
	}
	hsLen := int(buf[6])<<16 | int(buf[7])<<8 | int(buf[8])
	if hsLen+9 != len(buf) {
		return buf
	}
	skip := findExtBlock(buf)
	if skip == 0 || skip+2 > len(buf) {
		return buf
	}
	extLen := int(tlsU16(buf, skip))
	if skip+2+extLen != len(buf) {
		return buf
	}
	padTotal := target - len(buf)
	if padTotal < 4 || recLen+padTotal > 0xffff || extLen+padTotal > 0xffff {
		return buf
	}
	padOff := findTLSExtOffset(0x0015, buf, skip)
	if padOff > 0 {
		oldLen := int(tlsU16(buf, padOff+2))
		padEnd := padOff + 4 + oldLen
		if padEnd > len(buf) || oldLen+padTotal > 0xffff {
			return buf
		}
		out := make([]byte, len(buf)+padTotal)
		copy(out, buf[:padEnd])
		for i := padEnd; i < padEnd+padTotal; i++ {
			out[i] = 0
		}
		copy(out[padEnd+padTotal:], buf[padEnd:])
		putU16(out, padOff+2, uint16(oldLen+padTotal))
		buf = out
	} else {
		out := make([]byte, len(buf)+padTotal)
		copy(out, buf)
		putU16(out, len(buf), 0x0015)
		putU16(out, len(buf)+2, uint16(padTotal-4))
		buf = out
	}
	putU16(buf, 3, uint16(recLen+padTotal))
	newHS := hsLen + padTotal
	buf[6] = byte(newHS >> 16)
	buf[7] = byte(newHS >> 8)
	buf[8] = byte(newHS)
	putU16(buf, skip, uint16(extLen+padTotal))
	return buf
}

func changeSNI(fake []byte, host string) ([]byte, bool) {
	if len(fake) < 46 || !isTLSClientHello(fake) {
		return nil, false
	}
	recLen := int(tlsU16(fake, 3))
	if recLen+5 > len(fake) {
		return nil, false
	}
	limit := recLen + 5
	skip := findExtBlock(fake[:limit])
	if skip == 0 {
		return nil, false
	}
	extLen := int(tlsU16(fake, skip))
	if skip+2+extLen > limit {
		return nil, false
	}
	sniOff := findTLSExtOffset(0x0000, fake[:limit], skip)
	if sniOff == 0 || sniOff+9 >= limit {
		return nil, false
	}
	sniExtLen := int(tlsU16(fake, sniOff+2))
	oldLen := int(tlsU16(fake, sniOff+7))
	hostOff := sniOff + 9
	if sniExtLen < 5 || hostOff+oldLen > limit {
		return nil, false
	}
	newHost := appendFakeName(nil, host)
	if len(newHost) == 0 || len(newHost) > 0xfff0 {
		return nil, false
	}
	delta := len(newHost) - oldLen
	newLen := limit + delta
	if newLen < 46 || newLen > 65535 {
		return nil, false
	}
	out := make([]byte, newLen)
	copy(out, fake[:hostOff])
	copy(out[hostOff:], newHost)
	copy(out[hostOff+len(newHost):], fake[hostOff+oldLen:limit])
	hsLen := int(out[6])<<16 | int(out[7])<<8 | int(out[8])
	hsLen += delta
	if hsLen < 0 {
		return nil, false
	}
	putU16(out, 3, uint16(recLen+delta))
	out[6] = byte(hsLen >> 16)
	out[7] = byte(hsLen >> 8)
	out[8] = byte(hsLen)
	putU16(out, skip, uint16(extLen+delta))
	putU16(out, sniOff+2, uint16(sniExtLen+delta))
	listLen := int(tlsU16(out, sniOff+4))
	putU16(out, sniOff+4, uint16(listLen+delta))
	putU16(out, sniOff+7, uint16(len(newHost)))
	return out, true
}
