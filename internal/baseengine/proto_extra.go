package baseengine

import "strings"

const (
	ServerReplyUnknown = iota
	ServerReplyRecord
	ServerReplyAlert
	ServerReplyHelloRetry
	ServerReplyOther
)

func classifyServerReply(buf []byte) int {
	if len(buf) < 2 {
		return ServerReplyUnknown
	}
	if buf[0] == 0x15 {
		return ServerReplyAlert
	}
	if buf[0] != 0x16 {
		return ServerReplyOther
	}
	if len(buf) > 5 && buf[5] == 0x02 {
		return ServerReplyHelloRetry
	}
	if len(buf) > 5 && buf[5] == 0x01 {
		return ServerReplyRecord
	}
	return ServerReplyRecord
}

func isFatalTLS13Alert(buf []byte) bool {
	if len(buf) < 7 || buf[0] != 0x15 {
		return false
	}
	if tlsU16(buf, 3) < 2 {
		return false
	}
	return buf[5] == 2
}

func hasPQTLSHello(buf []byte) bool {
	if !isTLSClientHello(buf) {
		return false
	}
	skip := findExtBlock(buf)
	off := findTLSExtOffset(0x002b, buf, skip)
	if off == 0 || off+6 > len(buf) {
		return false
	}
	extLen := int(tlsU16(buf, off+2))
	if extLen < 3 {
		return false
	}
	listLen := int(buf[off+4])
	if listLen+1 > extLen || off+5+listLen > len(buf) {
		listLen = extLen - 1
	}
	for p := off + 5; p+1 < off+5+listLen; p += 2 {
		v := tlsU16(buf, p)
		if v == 0x11ec || v == 0x11ed || v == 0x6399 {
			return true
		}
	}
	return false
}

func normalizeHostASCII(host string) string {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	return h
}

var aiSmartDNSSuffixes = []string{
	"gemini.google.com",
	"generativelanguage.googleapis.com",
	"aistudio.google.com",
	"notebooklm.google.com",
	"labs.google",
	"chatgpt.com",
	"openai.com",
	"oaistatic.com",
	"oaiusercontent.com",
	"claude.ai",
	"anthropic.com",
	"claudeusercontent.com",
	"grok.com",
	"x.ai",
	"perplexity.ai",
	"copilot.microsoft.com",
	"sydney.bing.com",
}

var gameSmartDNSSuffixes = []string{
	"supercell.com",
	"supercell.net",
	"supercellid.com",
	"supercellstore.com",
	"brawlstars.com",
	"brawlstarsgame.com",
	"clashroyale.com",
	"clashroyaleapp.com",
	"clashofclans.com",
	"clashmini.com",
	"squadbustersgame.com",
	"haydaygame.com",
	"boombeach.com",
}

func isAISmartDNSDomain(host string) bool {
	return matchesAnySuffix(normalizeHostASCII(host), aiSmartDNSSuffixes)
}

func isGameSmartDNSDomain(host string) bool {
	return matchesAnySuffix(normalizeHostASCII(host), gameSmartDNSSuffixes)
}
