package baseengine

import (
	"encoding/binary"
	"testing"
)

func testDNSQuery(host string, qtype uint16) []byte {
	q := []byte{0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00}
	for _, label := range splitTestLabels(host) {
		q = append(q, byte(len(label)))
		q = append(q, label...)
	}
	q = append(q, 0, byte(qtype>>8), byte(qtype), 0, 1)
	return q
}

func splitTestLabels(host string) []string {
	var out []string
	cur := ""
	for i := 0; i < len(host); i++ {
		if host[i] == '.' {
			out = append(out, cur)
			cur = ""
			continue
		}
		cur += string(host[i])
	}
	if cur != "" {
		out = append(out, cur)
	}
	return out
}

func testDNSResponse(host string, qtype uint16, answers [][4]byte) []byte {
	q := testDNSQuery(host, qtype)
	resp := append([]byte(nil), q...)
	resp[2] = 0x81
	resp[3] = 0x80
	binary.BigEndian.PutUint16(resp[6:8], uint16(len(answers)))
	for _, ip := range answers {
		resp = append(resp, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4)
		resp = append(resp, ip[:]...)
	}
	return resp
}

func TestDNSQuestionAndSuppression(t *testing.T) {
	q := testDNSQuery("www.youtube.com", 1)
	parsed, ok := parseDNSQuestion(q)
	if !ok || parsed.name != "www.youtube.com" || parsed.qtype != 1 {
		t.Fatalf("parsed = %+v ok=%v", parsed, ok)
	}
	aaaa := testDNSQuery("www.youtube.com", 28)
	cfg4 := defaultConfig()
	cfg4.IPv6 = false
	if qa, ok := parseDNSQuestion(aaaa); !ok || !suppressQTypeFor(cfg4, qa.qtype) {
		t.Fatalf("aaaa suppression: %+v %v", qa, ok)
	}
	if qa, ok := parseDNSQuestion(aaaa); !ok || suppressQTypeFor(defaultConfig(), qa.qtype) {
		t.Fatalf("aaaa must stay enabled without --no-ipv6: %v", ok)
	}
	https := testDNSQuery("www.youtube.com", 65)
	if qh, ok := parseDNSQuestion(https); !ok || !suppressQTypeFor(cfg4, qh.qtype) {
		t.Fatalf("https suppression: %+v %v", qh, ok)
	}
	nodata := synthesizeDNSReply(aaaa, parsed, 0, nil)
	if nodata == nil {
		t.Fatal("nil nodata")
	}
	name, off, ok := decodeDNSName(nodata, 12)
	if !ok || name != "www.youtube.com" || binary.BigEndian.Uint16(nodata[off:off+2]) != 28 {
		t.Fatalf("nodata question = %q off=%d ok=%v", name, off, ok)
	}
	if nodata[2]&0x80 == 0 || nodata[3]&0x0F != 0 || binary.BigEndian.Uint16(nodata[6:8]) != 0 {
		t.Fatalf("nodata flags/count = %x", nodata[:12])
	}
	reply := synthesizeDNSReply(q, parsed, 0, []byte{142, 250, 1, 1})
	if reply == nil || binary.BigEndian.Uint16(reply[6:8]) != 1 {
		t.Fatalf("a reply = %v", reply)
	}
	answers := extractIPv4Answers(reply)
	if len(answers) != 1 || answers[0] != [4]byte{142, 250, 1, 1} {
		t.Fatalf("answers = %v", answers)
	}
}

func TestDNSThrottledReorder(t *testing.T) {
	resp := testDNSResponse("rr1---sn-test.googlevideo.com", 1, [][4]byte{
		{142, 251, 148, 10},
		{172, 217, 112, 20},
		{142, 250, 1, 1},
	})
	if allIPv4Throttled(resp) {
		t.Fatal("reply should contain clean ip")
	}
	if !reorderCleanIPv4(resp) {
		t.Fatal("reorder expected")
	}
	answers := extractIPv4Answers(resp)
	if answers[0] != [4]byte{142, 250, 1, 1} {
		t.Fatalf("first answer = %v", answers[0])
	}
	throttled := testDNSResponse("www.youtube.com", 1, [][4]byte{{142, 251, 150, 1}, {172, 217, 119, 2}})
	if !allIPv4Throttled(throttled) || hasCleanIPv4(throttled) {
		t.Fatal("all should be throttled")
	}
	if !isRUThrottledGFE([4]byte{142, 251, 159, 255}) || isRUThrottledGFE([4]byte{142, 251, 160, 1}) {
		t.Fatal("throttled range mismatch")
	}
}

func TestYouTubeDomainClassification(t *testing.T) {
	cases := map[string]bool{
		"www.youtube.com":              true,
		"rr1---sn-abc.googlevideo.com": true,
		"i.ytimg.com":                  true,
		"youtubei.googleapis.com":      true,
		"www.google.com":               false,
		"notyoutube.com":               false,
	}
	for host, want := range cases {
		if got := isYouTubeEcosystem(host); got != want {
			t.Fatalf("%s -> %v want %v", host, got, want)
		}
	}
	if !isSpecificGooglevideoNode("rr1---sn-abc.googlevideo.com") || isSpecificGooglevideoNode("redirector.googlevideo.com") {
		t.Fatal("specific node classification")
	}
	if !isRussianDomesticDomain("ya.ru") || !isRussianDomesticDomain("vk.com") || isRussianDomesticDomain("youtube.com") {
		t.Fatal("domestic classification")
	}
}

func TestTLSRecordCoalesceAndQUICDetection(t *testing.T) {
	orig := append([]byte(nil), defaultFakeTLS...)
	payload := orig[5:]
	cut := 100
	first := make([]byte, 5+cut)
	copy(first[:5], orig[:5])
	putU16(first, 3, uint16(cut))
	copy(first[5:], payload[:cut])
	second := make([]byte, 5+len(payload)-cut)
	copy(second[:5], orig[:5])
	putU16(second, 3, uint16(len(payload)-cut))
	copy(second[5:], payload[cut:])
	joined := append(first, second...)
	normalized := normalizeTLSHandshakeRecords(joined)
	if len(normalized) != len(orig) {
		t.Fatalf("len = %d want %d", len(normalized), len(orig))
	}
	for i := range orig {
		if normalized[i] != orig[i] {
			t.Fatalf("byte %d mismatch", i)
		}
	}
	if need := tlsHelloNeed(joined); need != len(joined) {
		t.Fatalf("tlsHelloNeed = %d want %d", need, len(joined))
	}
	quic := []byte{0xC3, 0x00, 0x00, 0x00, 0x01, 0x08}
	quic = append(quic, make([]byte, 8+1+4)...)
	if !isQUICInitial(quic) || !isQUICLongHeader(quic) {
		t.Fatal("quic initial not detected")
	}
	if isQUICInitial([]byte{0x40, 0, 0, 0, 1, 1, 1, 2, 3, 4, 0}) {
		t.Fatal("short header must not match")
	}
}

func TestHostCacheWildcard(t *testing.T) {
	cfg := defaultConfig()
	cfg.HostCache = true
	e := &Engine{cfg: cfg, hosts: make(map[string]hostCacheEntry), stats: newStats(cfg, Version)}
	e.hostCachePut("rr1---sn-abc.googlevideo.com", 2)
	if id, ok := e.hostCacheGet("rr2---sn-xyz.googlevideo.com"); !ok || id != 2 {
		t.Fatalf("wildcard cache = %d %v", id, ok)
	}
	if _, ok := e.hostCacheGet("www.example.com"); ok {
		t.Fatal("unexpected cache hit")
	}
}
