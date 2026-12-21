package baseengine

import (
	"bytes"
	"strings"
)

func analyze(buf []byte, info *ProtoInfo) {
	if info.Init {
		return
	}
	if isTLSClientHello(buf) {
		info.Type = ProtoHTTPS
		hostPos, hostLen := parseTLSHost(buf)
		info.HostPos = hostPos
		info.HostLen = hostLen
	} else if isHTTPRequest(buf) {
		info.Type = ProtoHTTP
		hostPos, hostLen := parseHTTPHost(buf)
		info.HostPos = hostPos
		info.HostLen = hostLen
		info.HeaderEnd = httpHeaderEnd(buf)
	}
	if info.HostPos > 0 && info.HostLen > 0 && info.HostPos+info.HostLen <= len(buf) {
		sldOff, sldLen := findSLD(buf[info.HostPos : info.HostPos+info.HostLen])
		info.SLDPos = info.HostPos + sldOff
		info.SLDLen = sldLen
	}
	info.Init = true
}

func genOffset(p Part, buf []byte, n int, lp int, info *ProtoInfo) int64 {
	pos := p.Pos
	flag := p.Flag
	if flag&(OffsetSNI|OffsetHost) != 0 {
		analyze(buf, info)
		if info.HostPos == 0 || info.HostLen == 0 {
			return -1
		}
		if flag&OffsetHeaderEnd != 0 {
			headerEnd := info.HeaderEnd
			if headerEnd <= 0 && info.Type == ProtoHTTP {
				headerEnd = httpHeaderEnd(buf)
			}
			if headerEnd <= 0 {
				headerEnd = len(buf)
			}
			pos += int64(headerEnd)
		} else if flag&OffsetSLDStart != 0 {
			pos += int64(info.SLDPos)
		} else if flag&OffsetSLD != 0 {
			pos += int64(info.SLDPos)
		} else if flag&OffsetMidSLD != 0 {
			pos += int64(info.SLDPos + info.SLDLen/2)
		} else {
			pos += int64(info.HostPos)
			if flag&OffsetEnd != 0 {
				pos += int64(info.HostLen)
			} else if flag&OffsetMid != 0 {
				pos += int64(info.HostLen / 2)
			} else if flag&OffsetRand != 0 && info.HostLen > 0 {
				pos += int64(randomInt(info.HostLen))
			}
		}
	} else if flag&OffsetRand != 0 {
		if n-lp > 0 {
			pos += int64(lp + randomInt(n-lp))
		}
	} else if flag&OffsetPacketMid != 0 {
		pos += int64(n / 2)
	} else if flag&OffsetMid != 0 {
		pos += int64(n / 2)
	} else if pos < 0 || flag&OffsetEnd != 0 {
		pos += int64(n)
	}
	return pos
}

func httpHeaderEnd(buf []byte) int {
	if idx := bytes.Index(buf, []byte("\r\n\r\n")); idx >= 0 {
		return idx + 4
	}
	if idx := bytes.Index(buf, []byte("\n\n")); idx >= 0 {
		return idx + 2
	}
	return len(buf)
}

func locateSNISpan(buf []byte) (int, int) {
	if !isTLSClientHello(buf) {
		return 0, 0
	}
	return parseTLSHost(buf)
}

func extractHost(buf []byte) string {
	var info ProtoInfo
	analyze(buf, &info)
	if info.HostPos > 0 && info.HostLen > 0 && info.HostPos+info.HostLen <= len(buf) {
		return strings.ToLower(string(buf[info.HostPos : info.HostPos+info.HostLen]))
	}
	return ""
}
