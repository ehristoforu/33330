package baseengine

import (
	"net/netip"
	"testing"
)

func FuzzParseDNSQuestion(f *testing.F) {
	f.Add([]byte{0, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 3, 'a', 'b', 'c', 0, 0, 1, 0, 1})
	f.Add(buildDNSQuery("example.com"))
	f.Fuzz(func(t *testing.T, data []byte) {
		_, _ = parseDNSQuestion(data)
		_ = dnsQuestionName(data)
		_ = extractIPv4Answers(data)
		_ = dnsMinTTL(data)
	})
}

func FuzzAnalyzeProtocols(f *testing.F) {
	f.Add(defaultFakeTLS)
	f.Add([]byte("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n"))
	f.Add([]byte{0x16, 0x03, 0x01, 0x00, 0x05, 0x01, 0x00, 0x00, 0x01, 0x00})
	f.Fuzz(func(t *testing.T, data []byte) {
		var info ProtoInfo
		analyze(data, &info)
		_ = classifyServerReply(data)
		_ = hasPQTLSHello(data)
		_ = isFatalTLS13Alert(data)
		_ = isQUICInitial(data)
		_ = clampMSSInTCPPacket(data, 1140)
	})
}

func BenchmarkAnalyzeTLS(b *testing.B) {
	for i := 0; i < b.N; i++ {
		var info ProtoInfo
		analyze(defaultFakeTLS, &info)
	}
}

func BenchmarkFilterDNSAnswers(b *testing.B) {
	resp := buildDNSResponse("rr1---sn-abc.googlevideo.com", [4]byte{203, 0, 113, 40})
	for i := 0; i < b.N; i++ {
		_, _ = filterDNSAnswersIPv4(resp, func(ip netip.Addr) bool { return false })
	}
}
