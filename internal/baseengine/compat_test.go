package baseengine

import (
	"bytes"
	"net/netip"
	"strings"
	"testing"
)

func TestParseVelaDslCompat(t *testing.T) {
	cfg, err := ParseConfig([]string{
		"-r1+s", "-r1+sm", "-s0+s", "-s0+sm", "-s0+se", "--wssize", "1:6", "-Y",
		"-At,r", "--hostfakesplit", "midsld,disorder", "-n", "mail.ru",
		"--new", "-f-1", "-Q", "orig,rand", "-r1+s", "--autottl", "2:3-4", "-n", "www.google.com",
		"--circular", "--host-cache",
		"-H", "googlevideo.com,youtube.com",
		"-M", "h,d,r,e", "--methodeol", "--mss", "200",
	})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(cfg.Groups) != 3 {
		t.Fatalf("groups = %d", len(cfg.Groups))
	}
	if !cfg.HostCache || !cfg.Circular {
		t.Fatalf("cfg flags host-cache=%v circular=%v", cfg.HostCache, cfg.Circular)
	}
	first := cfg.Groups[0]
	if !first.WSSize || first.WSSizeClamp != 1024 || first.WSSizeRestore != 2097152 || !first.DropSack {
		t.Fatalf("wssize group: %+v", first)
	}
	if len(first.TLSRec) != 2 || len(first.Parts) != 3 {
		t.Fatalf("first parts tlsrec=%d parts=%d", len(first.TLSRec), len(first.Parts))
	}
	hfs := cfg.Groups[1]
	if !hfs.HostFakeSplit || !hfs.HFSDisorder || hfs.HFSAnchor != 0 || len(hfs.FakeSNI) != 1 || hfs.FakeSNI[0] != "mail.ru" {
		t.Fatalf("hostfakesplit: %+v", hfs)
	}
	last := cfg.Groups[2]
	if last.FakeMod&(FakeOrig|FakeRand) != FakeOrig|FakeRand || last.AutoTTLDelta != 2 || last.AutoTTLMin != 3 || last.AutoTTLMax != 4 {
		t.Fatalf("fake group: %+v", last)
	}
	if len(last.Hosts) != 2 || last.Hosts[0] != "googlevideo.com" || last.Hosts[1] != "youtube.com" {
		t.Fatalf("hosts: %+v", last.Hosts)
	}
	if last.ModHTTP != HTTPHostMix|HTTPDomain|HTTPRMMix|HTTPUnixEOL || !last.MethodEOL || last.MSS != 200 {
		t.Fatalf("http/mss: %+v", last)
	}
	if len(last.Parts) != 1 || last.Parts[0].Mode != PartFake || last.Parts[0].Pos != -1 || last.Parts[0].Flag != OffsetEnd {
		t.Fatalf("fake part: %+v", last.Parts)
	}
	if last.Circular != true {
		t.Fatalf("circular not set")
	}
}

func TestParseChameleonAndAliases(t *testing.T) {
	cfg, err := ParseConfig([]string{
		"--chameleon", "--tls-mod", "orig,rand,dupsid,grease", "--tls-minor", "2",
		"--multisplit", "0+sm", "--multidisorder", "1", "--no-tlsrec",
		"--proto", "tls_client_hello", "-V", "443,8443", "--tiny-mss", "--udp-fake",
		"--autottl",
	})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	g := cfg.Groups[0]
	if g.FakeMod&(FakeOrig|FakeRand|FakeDupSID|FakeGrease) != FakeOrig|FakeRand|FakeDupSID|FakeGrease {
		t.Fatalf("fake mods = %d", g.FakeMod)
	}
	if !g.TLSMinorSet || g.TLSMinor != 2 {
		t.Fatalf("tlsminor = %v/%d", g.TLSMinorSet, g.TLSMinor)
	}
	if len(g.TLSRec) != 0 {
		t.Fatalf("tlsrec should be disabled: %+v", g.TLSRec)
	}
	if len(g.Ports) != 2 || g.Ports[0] != 443 || g.Ports[1] != 8443 {
		t.Fatalf("ports = %+v", g.Ports)
	}
	if g.MSS != 216 || g.UDPFake != 4 || g.AutoTTLDelta != 2 || g.AutoTTLMin != 3 || g.AutoTTLMax != 5 {
		t.Fatalf("defaults: mss=%d udp=%d autottl=%d:%d-%d", g.MSS, g.UDPFake, g.AutoTTLDelta, g.AutoTTLMin, g.AutoTTLMax)
	}
	if g.Proto&ProtoHTTPS == 0 {
		t.Fatalf("proto = %d", g.Proto)
	}
	if len(g.Parts) < 2 || g.Parts[len(g.Parts)-1].Mode != PartDisorder {
		t.Fatalf("parts = %+v", g.Parts)
	}
}

func TestHTTPTransformsVelaCompat(t *testing.T) {
	req := []byte("GET / HTTP/1.1\r\nHost: example.com\r\nUser-Agent: x\r\n\r\nbody")
	g := newGroup(0)
	g.ModHTTP = HTTPHostMix | HTTPDomain | HTTPRMMix | HTTPUnixEOL
	g.MethodEOL = true
	var info ProtoInfo
	out := applyTransforms(req, g, &info)
	if !bytes.HasPrefix(out, []byte("\n")) {
		t.Fatalf("methodeol prefix missing: %q", out[:minInt(12, len(out))])
	}
	if bytes.Contains(out, []byte("\r\n")) {
		t.Fatalf("unix eol not applied: %q", out)
	}
	if !bytes.Contains(out, []byte("hOsT:")) {
		t.Fatalf("host case missing: %q", out)
	}
	if !bytes.HasPrefix(out, []byte("\nGET  /")) {
		t.Fatalf("method space missing: %q", out[:minInt(12, len(out))])
	}
	if !bytes.Contains(out, []byte("eXaMpLe.cOm")) {
		t.Fatalf("domain case missing: %q", out)
	}
	if info.HostPos == 0 || info.HostLen != len("example.com") {
		t.Fatalf("analyze after transform: %+v", info)
	}
	if !bytes.HasSuffix(out, []byte("body")) {
		t.Fatalf("body changed: %q", out)
	}
}

func TestPositionAliases(t *testing.T) {
	cases := []struct {
		raw  string
		pos  int64
		flag int
	}{
		{"midsld", 0, OffsetSNI | OffsetMidSLD},
		{"endsld", -4, OffsetSNI | OffsetEnd},
		{"endhost", 0, OffsetSNI | OffsetEnd},
		{"sniext", 1, OffsetSNI},
		{"host+2", 2, OffsetSNI},
		{"0+sd", 0, OffsetSNI | OffsetSLDStart},
		{"0+he", 0, OffsetHost | OffsetHeaderEnd},
		{"0+nm", 0, OffsetPacketMid},
		{"3:4:2+sm", 3, OffsetSNI | OffsetMidSLD},
	}
	for _, tc := range cases {
		p := parsePartValue(PartSplit, tc.raw)
		if p.Pos != tc.pos || p.Flag != tc.flag {
			t.Fatalf("%s => pos=%d flag=%d", tc.raw, p.Pos, p.Flag)
		}
	}
	p := parsePartValue(PartFake, "-1")
	if p.Pos != -1 || p.Flag != OffsetEnd {
		t.Fatalf("negative default: %+v", p)
	}
}

func TestFakeCloneModsPreserveLength(t *testing.T) {
	orig := append([]byte(nil), defaultFakeTLS...)
	clone := cloneTLSWithMods(orig, "mail.ru", FakeOrig|FakeRand|FakeGrease|FakePadEncap|FakeRandExt)
	if clone == nil {
		t.Fatal("clone failed")
	}
	if len(clone) != len(orig) {
		t.Fatalf("length changed: %d != %d", len(clone), len(orig))
	}
	if !isTLSClientHello(clone) {
		t.Fatal("not TLS ClientHello")
	}
	host := extractHost(clone)
	if len(host) != len("www.wikipedia.org") || !strings.HasSuffix(host, ".mail.ru") {
		t.Fatalf("cloned host = %q", host)
	}
	randomHost := cloneTLSWithMods(orig, "google.com", FakeOrig|FakeRand|FakeRndSNI)
	if randomHost == nil || extractHost(randomHost) == "" || len(extractHost(randomHost)) != len("www.wikipedia.org") {
		t.Fatalf("rndsni host = %q", extractHost(randomHost))
	}
}

func TestHostFiltersAndWSSizeAdapt(t *testing.T) {
	hosts := parseHosts("*.Googlevideo.com, youtube.com;bad!host")
	if len(hosts) != 2 || hosts[0] != "googlevideo.com" || hosts[1] != "youtube.com" {
		t.Fatalf("hosts = %+v", hosts)
	}
	cfg := defaultConfig()
	g := newGroup(0)
	parseWSSize(g, "1:6", cfg)
	if !g.WSSize || g.WSSizeClamp != 1024 || g.WSSizeRestore != 2097152 {
		t.Fatalf("wssize = %+v", g)
	}
	parseWSSize(g, "8192:65536", cfg)
	if g.WSSizeClamp != 8192 || g.WSSizeRestore != 65536 {
		t.Fatalf("wssize explicit = %+v", g)
	}
}

func TestShortWTimeoutAndWSSizeCompatibility(t *testing.T) {
	cfg, err := ParseConfig([]string{"-W0.8:2:16384", "-W2:2"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if cfg.TLSTimeoutMS != 800 || cfg.TLSToCountLim != 2 || cfg.TLSToBytesLim != 16384 {
		t.Fatalf("timeout = %d/%d/%d", cfg.TLSTimeoutMS, cfg.TLSToCountLim, cfg.TLSToBytesLim)
	}
	g := cfg.Groups[0]
	if !g.WSSize || g.WSSizeClamp != 1024 || g.WSSizeRestore != 2097152 {
		t.Fatalf("wssize short compatibility: %+v", g)
	}
}

func TestCircularSelectionRotates(t *testing.T) {
	cfg := defaultConfig()
	cfg.Circular = true
	cfg.Groups = []*Group{newGroup(0), newGroup(1)}
	cfg.Groups[0].Circular = true
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	sni := []byte("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n")
	a := e.selectTCPGroup(netip.MustParseAddr("1.2.3.4"), 80, sni, "example.com", map[int]bool{}, 0)
	b := e.selectTCPGroup(netip.MustParseAddr("1.2.3.4"), 80, sni, "example.com", map[int]bool{}, 0)
	if a == nil || b == nil || a.ID == b.ID {
		t.Fatalf("rotation failed: %+v %+v", a, b)
	}
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}
