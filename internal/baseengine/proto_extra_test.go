package baseengine

import (
	"encoding/binary"
	"net/netip"
	"testing"
	"time"
)

func TestClassifyServerReplyAndPQTLS(t *testing.T) {
	if got := classifyServerReply([]byte{0x15, 0x03, 0x03, 0x00, 0x02, 0x02, 0x28}); got != ServerReplyAlert {
		t.Fatalf("alert classify = %v", got)
	}
	if !isFatalTLS13Alert([]byte{0x15, 0x03, 0x03, 0x00, 0x02, 0x02, 0x28}) {
		t.Fatal("fatal alert not detected")
	}
	if got := classifyServerReply([]byte{0x16, 0x03, 0x03, 0x00, 0x03, 0x02, 0x00}); got != ServerReplyHelloRetry {
		t.Fatalf("hrr classify = %v", got)
	}
	if hasPQTLSHello(defaultFakeTLS) {
		t.Fatal("classic hello must not report PQ-TLS")
	}
	hi := buildMinimalHelloWithSupportedVersions([]uint16{0x0304, 0x11ec})
	if !hasPQTLSHello(hi) {
		t.Fatal("PQ-TLS not detected")
	}
}

func buildMinimalHelloWithSupportedVersions(versions []uint16) []byte {
	extLen := len(versions)*2 + 1
	ext := []byte{0x00, 0x2b, byte(extLen >> 8), byte(extLen), byte(len(versions) * 2)}
	for _, v := range versions {
		ext = append(ext, byte(v>>8), byte(v))
	}
	body := []byte{0x03, 0x03}
	body = append(body, make([]byte, 32)...)
	body = append(body, 0x00, 0x00, 0x02, 0x13, 0x01, 0x01, 0x00)
	body = append(body, byte(len(ext)>>8), byte(len(ext)))
	body = append(body, ext...)
	hs := []byte{0x01, byte(len(body) >> 16), byte(len(body) >> 8), byte(len(body))}
	hs = append(hs, body...)
	rec := []byte{0x16, 0x03, 0x01, byte(len(hs) >> 8), byte(len(hs))}
	return append(rec, hs...)
}

func TestClampMSSInTCPPacket(t *testing.T) {
	pkt := buildIPv4SYNWithMSS(1460)
	if !clampMSSInTCPPacket(pkt, 1140) {
		t.Fatal("mss not clamped")
	}
	ihl := int(pkt[0]&0x0f) * 4
	tcp := pkt[ihl:]
	mssOff := 22
	if got := tlsU16(tcp, mssOff); got != 1140 {
		t.Fatalf("mss = %d", got)
	}
	if tcpChecksum(pkt[12:16], pkt[16:20], tcp) != 0 {
		t.Fatal("checksum invalid after clamp")
	}
	if clampMSSInTCPPacket(pkt, 1140) {
		t.Fatal("second clamp should be no-op")
	}
}

func buildIPv4SYNWithMSS(mss uint16) []byte {
	pkt := make([]byte, 20+24)
	pkt[0] = 0x45
	pkt[2], pkt[3] = 0x00, byte(len(pkt))
	pkt[8] = 64
	pkt[9] = 6
	copy(pkt[12:16], []byte{198, 18, 0, 1})
	copy(pkt[16:20], []byte{93, 184, 216, 34})
	tcp := pkt[20:]
	copy(tcp[0:2], []byte{0x30, 0x39})
	copy(tcp[2:4], []byte{0x01, 0xbb})
	tcp[12] = 6 << 4
	tcp[13] = 0x02
	copy(tcp[20:24], []byte{2, 4, byte(mss >> 8), byte(mss)})
	sum := tcpChecksum(pkt[12:16], pkt[16:20], tcp)
	tcp[16], tcp[17] = byte(sum>>8), byte(sum)
	return pkt
}

func TestSmartDNSSynthesis(t *testing.T) {
	cfg := defaultConfig()
	cfg.YouTubeProxyIP = netip.MustParseAddr("203.0.113.10")
	cfg.AIDNSIP = netip.MustParseAddr("203.0.113.20")
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	d := newDNSResolver(cfg, e)
	q := buildDNSQuery("www.youtube.com")
	resp, ok := d.synthOrForward(q)
	if !ok {
		t.Fatal("youtube synth missing")
	}
	ans := extractIPv4Answers(resp)
	if len(ans) != 1 || ans[0] != [4]byte{203, 0, 113, 10} {
		t.Fatalf("answers = %+v", ans)
	}
	q2 := buildDNSQuery("chatgpt.com")
	resp2, ok := d.synthOrForward(q2)
	if !ok || extractIPv4Answers(resp2)[0] != [4]byte{203, 0, 113, 20} {
		t.Fatalf("ai synth failed: %+v", resp2)
	}
	q3 := buildDNSQuery("example.org")
	if _, ok := d.synthOrForward(q3); ok {
		t.Fatal("unexpected synth for unrelated host")
	}
	qq := parseMustDNSQuestion(t, q)
	resp3 := synthesizeDNSReply(q, qq, 0, []byte{203, 0, 113, 11})
	host := "rr1---sn-abc.googlevideo.com"
	d.pinMediaHost(host, resp3)
	respTwo := buildDNSResponse(host, [4]byte{198, 51, 100, 7})
	binary.BigEndian.PutUint16(respTwo[6:8], 2)
	respTwo = append(respTwo, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 203, 0, 113, 11)
	if !d.applyMediaPin(host, respTwo) {
		t.Fatal("pinned media ip must be moved first")
	}
	if got := extractIPv4Answers(respTwo)[0]; got != [4]byte{203, 0, 113, 11} {
		t.Fatalf("pinned answer first = %v", got)
	}
	d.markMediaDegraded(netip.MustParseAddr("203.0.113.11"))
	respThree := buildDNSResponse(host, [4]byte{198, 51, 100, 7})
	binary.BigEndian.PutUint16(respThree[6:8], 2)
	respThree = append(respThree, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 203, 0, 113, 11)
	if d.applyMediaPin(host, respThree) {
		t.Fatal("degraded media ip must be unpinned")
	}
}

func parseMustDNSQuestion(t *testing.T, q []byte) dnsQuestion {
	t.Helper()
	parsed, ok := parseDNSQuestion(q)
	if !ok {
		t.Fatal("bad question")
	}
	return parsed
}

func TestDeadIPTracker(t *testing.T) {
	tr := newDeadIPTracker()
	ip := netip.MustParseAddr("198.51.100.10")
	now := time.Now()
	if tr.noteSynTimeout(ip, now) {
		t.Fatal("first strike must not quarantine")
	}
	if tr.noteSynTimeout(ip, now.Add(time.Second)) {
		t.Fatal("burst strike must be deduped")
	}
	if !tr.noteSynTimeout(ip, now.Add(2*time.Second)) {
		t.Fatal("second strike should quarantine")
	}
	if !tr.quarantined(ip, now.Add(3*time.Second)) {
		t.Fatal("ip should be quarantined")
	}
	if tr.quarantined(ip, now.Add(20*time.Second)) {
		t.Fatal("quarantine should expire")
	}
	tr.markOK(ip, now.Add(21*time.Second))
	for i := 0; i < 3; i++ {
		ts := now.Add(21*time.Second + time.Duration(i+1)*3*time.Second)
		if tr.noteSynTimeout(ip, ts) {
			t.Fatalf("proven ip quarantined too early at strike %d", i+1)
		}
	}
	if !tr.noteSynTimeout(ip, now.Add(21*time.Second+15*time.Second)) {
		t.Fatal("proven ip should quarantine on fourth strike")
	}
	tr2 := newDeadIPTracker()
	ip2 := netip.MustParseAddr("198.51.100.11")
	if tr2.noteTLSBlackhole(ip2, now) {
		t.Fatal("single tls blackhole must not quarantine")
	}
	if !tr2.noteTLSBlackhole(ip2, now.Add(2*time.Second)) {
		t.Fatal("repeated tls blackhole should quarantine")
	}
	if !tr2.quarantined(ip2, now.Add(3*time.Second)) {
		t.Fatal("ip should be quarantined after repeated blackholes")
	}
	if tr2.quarantined(ip2, now.Add(50*time.Second)) {
		t.Fatal("tls blackhole quarantine should expire")
	}
}

func TestFilterDegradedMediaNeverDropsAll(t *testing.T) {
	d := &dnsResolver{
		pinnedMedia:   make(map[string]dnsPinEntry),
		degradedMedia: make(map[netip.Addr]time.Time),
	}
	q := buildDNSQuery("rr1---sn-abc.googlevideo.com")
	qq := parseMustDNSQuestion(t, q)
	resp := synthesizeDNSReply(q, qq, 0, []byte{203, 0, 113, 11})
	ip := netip.MustParseAddr("203.0.113.11")
	d.markMediaDegraded(ip)
	if filtered, changed := d.filterDegradedMedia(resp); changed || len(extractIPv4Answers(filtered)) != 1 {
		t.Fatal("all-degraded answers must be preserved")
	}
	d.clearMediaDegraded(ip)
	if d.isMediaDegraded(ip) {
		t.Fatal("cleared media ip still degraded")
	}
	merged, ok := appendIPv4Answers(buildDNSResponse("rr1---sn-abc.googlevideo.com", [4]byte{142, 251, 150, 1}), []netip.Addr{netip.MustParseAddr("93.184.216.34")})
	if !ok || len(extractIPv4Answers(merged)) != 2 {
		t.Fatal("diverse answers must be appended")
	}
	if _, ok := appendIPv4Answers(buildDNSResponse("rr1---sn-abc.googlevideo.com", [4]byte{93, 184, 216, 34}), []netip.Addr{netip.MustParseAddr("93.184.216.34")}); ok {
		t.Fatal("duplicate answer must not be appended")
	}
	host := "rr1---sn-abc.googlevideo.com"
	two := buildDNSResponse(host, [4]byte{203, 0, 113, 11})
	binary.BigEndian.PutUint16(two[6:8], 2)
	two = append(two, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 93, 184, 216, 34)
	d.markMediaDegraded(ip)
	if filtered, changed := d.filterDegradedMedia(two); !changed || extractIPv4Answers(filtered)[0] != [4]byte{93, 184, 216, 34} {
		t.Fatal("healthy media ip must be promoted ahead of degraded")
	}
	if len(extractIPv4Answers(two)) != 2 {
		t.Fatal("degraded answer must not be dropped")
	}
}

func TestSmartDNSConfigFlags(t *testing.T) {
	cfg, err := ParseConfig([]string{"--youtube-proxy-ip=203.0.113.10", "--ai-dns-ip", "203.0.113.20", "--game-dns-ip=203.0.113.30"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if cfg.YouTubeProxyIP.String() != "203.0.113.10" || cfg.AIDNSIP.String() != "203.0.113.20" || cfg.GameDNSIP.String() != "203.0.113.30" {
		t.Fatalf("smart dns ips = %v %v %v", cfg.YouTubeProxyIP, cfg.AIDNSIP, cfg.GameDNSIP)
	}
	cfg2, err := ParseConfig([]string{"--ai-dns-ip=bad"})
	if err != nil {
		t.Fatalf("parse bad: %v", err)
	}
	if cfg2.AIDNSIP.IsValid() {
		t.Fatal("invalid ip must be ignored")
	}
}

func TestDegradedMediaFilter(t *testing.T) {
	qname := "rr1---sn-abc.googlevideo.com"
	ip1 := [4]byte{203, 0, 113, 40}
	ip2 := [4]byte{203, 0, 113, 41}
	resp := buildDNSResponse(qname, ip1)
	extra := []byte{0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 1, 0x2C, 0, 4}
	extra = append(extra, ip2[:]...)
	resp = append(resp, extra...)
	resp[7] = 2
	filtered, changed := filterDNSAnswersIPv4(resp, func(ip netip.Addr) bool {
		return ip == netip.AddrFrom4(ip1)
	})
	if !changed {
		t.Fatal("degraded answer not removed")
	}
	if filtered[7] != 1 {
		t.Fatalf("ancount = %d", filtered[7])
	}
	ans := extractIPv4Answers(filtered)
	if len(ans) != 1 || ans[0] != ip2 {
		t.Fatalf("answers = %+v", ans)
	}
	_, changed = filterDNSAnswersIPv4(filtered, func(ip netip.Addr) bool { return false })
	if changed {
		t.Fatal("unexpected change without degraded ips")
	}
}

func TestDNSNoFallbackFlag(t *testing.T) {
	cfg, err := ParseConfig([]string{"--dns-no-fallback"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if !cfg.DNSNoFallback {
		t.Fatal("strict dns flag not set")
	}
}
