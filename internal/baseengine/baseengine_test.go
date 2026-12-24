package baseengine

import (
	"encoding/binary"
	"net/netip"
	"testing"
	"time"
)

func strategyArgs() []string {
	return []string{
		"desync", "--ip", "127.0.0.1", "--port", "1080",
		"-T1.5:16384", "-W0.8:2:16384", "-Kq", "--drop-quic",
		"-An", "-Ku", "-V443", "--rst",
		"-An", "-Kd", "--udp-ttl", "0", "-l", ":discord", "-a6",
		"-An", "-Kh", "-V80", "-Mh", "-s1+h",
		"-An", "-Kt", "-o1", "-s1+s", "-d3+s", "-r1+sl",
		"-At,s", "-Kt", "-n", "www.google.com", "-Qr,d", "-l", ":tlsfake",
		"--tls-pad", "1500", "-r1+sl", "-f-1", "-t6", "--autottl", "2:3-12",
	}
}

func TestParseStrategyConfig(t *testing.T) {
	cfg, err := ParseConfig(strategyArgs())
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if cfg.ListenIP != "127.0.0.1" || cfg.ListenPort != 1080 {
		t.Fatalf("listen = %s:%d", cfg.ListenIP, cfg.ListenPort)
	}
	if cfg.TimeoutMS != 1500 || cfg.TCPToBytesLim != 16384 {
		t.Fatalf("tcp timeout = %d/%d", cfg.TimeoutMS, cfg.TCPToBytesLim)
	}
	if cfg.TLSTimeoutMS != 800 || cfg.TLSToCountLim != 2 || cfg.TLSToBytesLim != 16384 {
		t.Fatalf("tls timeout = %d/%d/%d", cfg.TLSTimeoutMS, cfg.TLSToCountLim, cfg.TLSToBytesLim)
	}
	if len(cfg.Groups) != 6 {
		t.Fatalf("groups = %d", len(cfg.Groups))
	}
	quic := cfg.Groups[0]
	if quic.Proto != ProtoUDP|ProtoQUIC || !quic.DropQuic {
		t.Fatalf("group 0: proto=%d drop=%v", quic.Proto, quic.DropQuic)
	}
	udp := cfg.Groups[1]
	if udp.Proto != ProtoUDP || udp.PortFrom != 443 || udp.PortTo != 443 || !udp.RST {
		t.Fatalf("group 1: %+v", udp)
	}
	discord := cfg.Groups[2]
	if discord.Proto != ProtoUDP|ProtoDiscord || discord.UDPTTL != 0 || discord.UDPFake != 6 || string(discord.FakeData) != "discord" {
		t.Fatalf("group 2: %+v", discord)
	}
	http := cfg.Groups[3]
	if http.Proto != ProtoTCP|ProtoHTTP || http.PortFrom != 80 || http.ModHTTP != HTTPHostMix || len(http.Parts) != 1 {
		t.Fatalf("group 3: %+v", http)
	}
	if http.Parts[0].Mode != PartSplit || http.Parts[0].Pos != 1 || http.Parts[0].Flag != OffsetHost {
		t.Fatalf("http part: %+v", http.Parts[0])
	}
	tls := cfg.Groups[4]
	if tls.Proto != ProtoTCP|ProtoHTTPS || len(tls.Parts) != 3 || len(tls.TLSRec) != 1 {
		t.Fatalf("group 4: %+v", tls)
	}
	if tls.TLSRec[0].Flag != OffsetSNI|OffsetMidSLD || tls.TLSRec[0].Pos != 1 {
		t.Fatalf("tlsrec: %+v", tls.TLSRec[0])
	}
	fake := cfg.Groups[5]
	if fake.Detect != DetectTO|DetectTLS {
		t.Fatalf("detect = %d", fake.Detect)
	}
	if fake.FakeMod != FakeRand|FakeDupSID || fake.TLSPad != 1500 || fake.TTL != 6 {
		t.Fatalf("fake: %+v", fake)
	}
	if fake.AutoTTLDelta != 2 || fake.AutoTTLMin != 3 || fake.AutoTTLMax != 12 {
		t.Fatalf("autottl: %+v", fake)
	}
	if len(fake.FakeSNI) != 1 || fake.FakeSNI[0] != "www.google.com" || string(fake.FakeData) != "tlsfake" {
		t.Fatalf("fake data: %+v", fake)
	}
	if len(fake.Parts) != 1 || fake.Parts[0].Mode != PartFake || fake.Parts[0].Pos != -1 {
		t.Fatalf("fake part: %+v", fake.Parts)
	}
}

func TestParseInlineOptions(t *testing.T) {
	cfg, err := ParseConfig([]string{
		"--ip=127.0.0.1", "--port=1081", "--mss=1200",
		"--rcvbuf", "2048:262144", "--udp-pad", "2:10:100",
		"--udp-redirect", "198.18.0.2:53=1.1.1.1:53",
		"--tls-pad=1400", "--autottl=3:4-10",
	})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	g := cfg.Groups[0]
	if cfg.ListenPort != 1081 || g.MSS != 1200 || g.Rcvbuf != 2048 || g.RcvbufRestore != 262144 {
		t.Fatalf("cfg = %+v group=%+v", cfg, g)
	}
	if g.UDPPadInc != 2 || g.UDPPadMin != 10 || g.UDPPadMax != 100 {
		t.Fatalf("udp pad: %+v", g)
	}
	if cfg.UDPRedirect["198.18.0.2:53"] != "1.1.1.1:53" {
		t.Fatalf("redirect: %+v", cfg.UDPRedirect)
	}
	if g.TLSPad != 1400 || g.AutoTTLDelta != 3 || g.AutoTTLMin != 4 || g.AutoTTLMax != 10 {
		t.Fatalf("tls/autottl: %+v", g)
	}
}

func TestTLSHostTransforms(t *testing.T) {
	if host := extractHost(defaultFakeTLS); host != "www.wikipedia.org" {
		t.Fatalf("default host = %q", host)
	}
	changed, ok := changeSNI(append([]byte(nil), defaultFakeTLS...), "example.com")
	if !ok {
		t.Fatal("changeSNI failed")
	}
	if host := extractHost(changed); host != "example.com" {
		t.Fatalf("changed host = %q", host)
	}
	padded := padTLSClientHello(changed, 1500)
	if len(padded) != 1500 {
		t.Fatalf("padded len = %d", len(padded))
	}
	if host := extractHost(padded); host != "example.com" {
		t.Fatalf("padded host = %q", host)
	}
}

func TestSelectTCPGroup(t *testing.T) {
	cfg, err := ParseConfig(strategyArgs())
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	dst := netip.MustParseAddr("142.250.1.1")
	tried := make(map[int]bool)
	first := e.selectTCPGroup(dst, 443, defaultFakeTLS, "www.wikipedia.org", tried, 0)
	if first == nil || first.ID != 4 {
		t.Fatalf("first = %+v", first)
	}
	tried[4] = true
	next := e.selectTCPGroup(dst, 443, defaultFakeTLS, "www.wikipedia.org", tried, DetectTO)
	if next == nil || next.ID != 5 {
		t.Fatalf("next = %+v", next)
	}
	none := e.selectTCPGroup(dst, 443, defaultFakeTLS, "www.wikipedia.org", tried, DetectHTTP)
	if none != nil {
		t.Fatalf("unexpected group %+v", none)
	}
	connFallback := e.selectTCPGroup(dst, 443, defaultFakeTLS, "www.wikipedia.org", tried, DetectConn)
	if connFallback == nil || connFallback.ID != 5 {
		t.Fatalf("connection failure must reach detect group: %+v", connFallback)
	}
	httpReq := []byte("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n")
	triedHTTP := make(map[int]bool)
	httpGroup := e.selectTCPGroup(netip.MustParseAddr("1.2.3.4"), 80, httpReq, "example.com", triedHTTP, 0)
	if httpGroup == nil || httpGroup.ID != 3 {
		t.Fatalf("http group = %+v", httpGroup)
	}
}

func TestBuildUDPPacketIPv4(t *testing.T) {
	src := netip.MustParseAddr("1.2.3.4")
	dst := netip.MustParseAddr("5.6.7.8")
	pkt := buildUDPPacket(src, 1234, dst, 53, []byte{1, 2, 3})
	if len(pkt) != 31 || pkt[0] != 0x45 || pkt[9] != 17 {
		t.Fatalf("packet = %x", pkt)
	}
	if binary.BigEndian.Uint16(pkt[2:4]) != 31 || binary.BigEndian.Uint16(pkt[24:26]) != 11 {
		t.Fatal("bad lengths")
	}
	sum := 0
	for i := 0; i < 20; i += 2 {
		sum += int(binary.BigEndian.Uint16(pkt[i : i+2]))
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	if sum != 0xffff {
		t.Fatalf("checksum = %x", sum)
	}
	if pkt[28] != 1 || pkt[29] != 2 || pkt[30] != 3 {
		t.Fatal("bad payload")
	}
}

func TestDNSMinTTL(t *testing.T) {
	resp := []byte{
		0x12, 0x34, 0x81, 0x80, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
		0x03, 'w', 'w', 'w', 0x07, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0x03, 'c', 'o', 'm', 0x00,
		0x00, 0x01, 0x00, 0x01,
		0xc0, 0x0c, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x78, 0x00, 0x04, 1, 2, 3, 4,
	}
	if got := dnsMinTTL(resp); got != 120*time.Second {
		t.Fatalf("ttl = %v", got)
	}
	binary.BigEndian.PutUint32(resp[39:43], 5)
	if got := dnsMinTTL(resp); got != 30*time.Second {
		t.Fatalf("clamped ttl = %v", got)
	}
}

func TestSocksUDPResponse(t *testing.T) {
	resp := buildSocksUDPResponse("1.2.3.4", 53, []byte{9})
	host, port, payload, ok := parseSocksUDPHeader(resp)
	if !ok || host != "1.2.3.4" || port != 53 || len(payload) != 1 || payload[0] != 9 {
		t.Fatalf("parsed = %q %d %v %v", host, port, payload, ok)
	}
}
