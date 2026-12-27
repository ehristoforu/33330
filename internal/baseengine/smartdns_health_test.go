package baseengine

import (
	"context"
	"crypto/tls"
	"encoding/binary"
	"io"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"strconv"
	"testing"
	"time"
)

func TestAIProxyHealthTracker(t *testing.T) {
	now := time.Unix(1_700_000_000, 0)
	h := newAIProxyHealth()
	h.now = func() time.Time { return now }
	ip := netip.MustParseAddr("203.0.113.5")
	if h.isDead(ip) {
		t.Fatal("unknown proxy must not be dead")
	}
	h.markDead(ip)
	if !h.isDead(ip) {
		t.Fatal("marked dead must be reported")
	}
	now = now.Add(aiProxyHealthTTL + time.Second)
	if h.isDead(ip) {
		t.Fatal("expired dead mark must clear")
	}
	calls := 0
	h.probe = func(addr netip.Addr) bool {
		calls++
		return addr == ip
	}
	if !h.validate(ip) || calls != 1 {
		t.Fatalf("validate healthy: %v calls=%d", false, calls)
	}
	if !h.validate(ip) || calls != 1 {
		t.Fatalf("cached validate should not probe again: calls=%d", calls)
	}
	bad := netip.MustParseAddr("203.0.113.6")
	if h.validate(bad) {
		t.Fatal("bad proxy must validate false")
	}
	if !h.isDead(bad) {
		t.Fatal("failed probe must mark dead")
	}
}

func TestFilterDeadAIAnswersAndSynth(t *testing.T) {
	e := NewEngine(&Config{AIDNSIP: netip.MustParseAddr("203.0.113.5")})
	resp := buildDNSResponse("chatgpt.com", [4]byte{203, 0, 113, 5})
	e.markAIProxyDead(netip.MustParseAddr("203.0.113.5"))
	filtered, changed := e.filterDeadAIAnswers(resp)
	if !changed {
		t.Fatal("dead AI answer must be filtered")
	}
	if len(extractIPv4Answers(filtered)) != 0 {
		t.Fatalf("answers left: %d", len(extractIPv4Answers(filtered)))
	}
	if _, synth := e.dns.smartSynth(buildDNSQuery("chatgpt.com")); synth {
		t.Fatal("smart synth must skip dead AI proxy")
	}
	query := buildDNSQuery("chatgpt.com")
	if resp2, synth := e.dns.smartSynth(query); synth || resp2 != nil {
		t.Fatal("dead AI proxy must fall through")
	}
	zero := buildDNSResponse("chatgpt.com", [4]byte{0, 0, 0, 0})
	if filteredZero, changed := e.filterDeadAIAnswers(zero); !changed || len(extractIPv4Answers(filteredZero)) != 0 {
		t.Fatal("zero sinkhole answer must be filtered")
	}
	e.dns.cache["chatgpt"] = dnsCacheEntry{resp: buildDNSResponse("chatgpt.com", [4]byte{1, 2, 3, 4}), expires: time.Now().Add(time.Minute)}
	e.dns.cache["example"] = dnsCacheEntry{resp: buildDNSResponse("example.com", [4]byte{93, 184, 216, 34}), expires: time.Now().Add(time.Minute)}
	e.markAIProxyDead(netip.MustParseAddr("203.0.113.9"))
	if _, ok := e.dns.cache["chatgpt"]; ok {
		t.Fatal("AI cache entry must be purged when proxy dies")
	}
	if _, ok := e.dns.cache["example"]; !ok {
		t.Fatal("unrelated cache entry must survive")
	}
}

func TestFullTunnelDNSCacheAndClassify(t *testing.T) {
	e := NewEngine(&Config{})
	d := e.dns
	query := buildDNSQuery("example.com")
	decision, wire := d.classifyFullTunnelDNS(query)
	if decision != FTForwardViaWarp || wire != nil {
		t.Fatalf("cold decision = %v wire=%d", decision, len(wire))
	}
	resp := buildDNSResponse("example.com", [4]byte{93, 184, 216, 34})
	d.recordFullTunnelReply(resp)
	decision, wire = d.classifyFullTunnelDNS(query)
	if decision != FTSynthesize || len(wire) == 0 {
		t.Fatalf("cached decision = %v wire=%d", decision, len(wire))
	}
	if len(extractIPv4Answers(wire)) != 1 {
		t.Fatal("cached answers lost")
	}
	aaaa := append([]byte(nil), query...)
	binary.BigEndian.PutUint16(aaaa[len(aaaa)-4:len(aaaa)-2], 28)
	if decision, wire := d.classifyFullTunnelDNS(aaaa); decision != FTSynthesize || len(wire) == 0 {
		t.Fatalf("AAAA must be suppressed: %v", decision)
	}
	canary := buildDNSQuery("use-application-dns.net")
	if decision, wire := d.classifyFullTunnelDNS(canary); decision != FTSynthesize || len(wire) < 12 || wire[3]&0x0f != 3 {
		t.Fatalf("canary must NXDOMAIN: %v wire=%d", decision, len(wire))
	}
	direct := NewEngine(&Config{DomainRules: []DomainRule{{Pattern: "direct.example", Action: "direct"}}})
	if decision, _ := direct.dns.classifyFullTunnelDNS(buildDNSQuery("sub.direct.example")); decision != FTResolveLocally {
		t.Fatalf("direct rule should resolve locally: %v", decision)
	}
}

func TestDiverseIPv4MergeAndDiscoverySelect(t *testing.T) {
	merged := mergeDiverseIPv4(
		[]netip.Addr{netip.MustParseAddr("142.251.150.1")},
		[]netip.Addr{
			netip.MustParseAddr("172.217.115.1"),
			netip.MustParseAddr("8.8.8.8"),
			netip.MustParseAddr("8.8.8.8"),
			netip.MustParseAddr("192.168.1.1"),
		},
	)
	if len(merged) != 3 {
		t.Fatalf("merged = %v", merged)
	}
	if merged[0].String() != "8.8.8.8" {
		t.Fatalf("clean IP must be first: %v", merged)
	}
	if !allAddrsThrottled(merged[1:]) {
		t.Fatal("throttled tail expected")
	}
	proxies := selectYouTubeProxyIPs(map[string][][4]byte{
		"b.example": {{142, 250, 1, 1}, {198, 51, 100, 10}, {198, 51, 100, 10}},
		"a.example": {{203, 0, 113, 7}, {10, 0, 0, 1}},
	})
	if len(proxies) != 2 {
		t.Fatalf("proxies = %v", proxies)
	}
	if proxies[0].Resolver != "a.example" || proxies[1].Resolver != "b.example" {
		t.Fatalf("sort/resolver wrong: %v", proxies)
	}
	if isGoogleOwnedIPV4(netip.MustParseAddr("142.250.1.1")) == false {
		t.Fatal("google prefix must be detected")
	}
}

func TestCustomDoHPortFlagsAndExchange(t *testing.T) {
	cfg, err := ParseConfig([]string{"--doh-port", "8443", "--dot-port=8853"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if cfg.DoHPort != 8443 || cfg.DoTPort != 8853 {
		t.Fatalf("ports = %d/%d", cfg.DoHPort, cfg.DoTPort)
	}
	addr := dohEndpointAddr(dohEndpoint{ip: "127.0.0.1", port: 9443}, 0)
	if addr != "127.0.0.1:9443" {
		t.Fatalf("addr = %s", addr)
	}
	if got := dotEndpointAddr(dotEndpoint{ip: "127.0.0.1"}, 8853); got != "127.0.0.1:8853" {
		t.Fatalf("dot addr = %s", got)
	}
	srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(io.LimitReader(r.Body, 4096))
		resp := buildDNSResponse("example.com", [4]byte{93, 184, 216, 34})
		if len(body) >= 2 {
			resp[0], resp[1] = body[0], body[1]
		}
		w.Header().Set("Content-Type", "application/dns-message")
		_, _ = w.Write(resp)
	}))
	defer srv.Close()
	u, err := url.Parse(srv.URL)
	if err != nil {
		t.Fatal(err)
	}
	port, _ := strconv.Atoi(u.Port())
	query := buildDNSQuery("example.com")
	resp, err := exchangeDoHTLS(context.Background(), dohEndpoint{host: "example.com", path: "/dns-query", ip: "127.0.0.1"}, query, 2*time.Second, port, &tls.Config{InsecureSkipVerify: true})
	if err != nil {
		t.Fatalf("exchange: %v", err)
	}
	if len(extractIPv4Answers(resp)) != 1 {
		t.Fatal("doh response answers missing")
	}
}

func TestCustomDoHConfigFlags(t *testing.T) {
	cfg, err := ParseConfig([]string{
		"--dns-servers", "31.31.207.68,95.85.240.254",
		"--doh-url", "https://d.webshiftvpn.ru/dns-query",
		"--doh-ip=31.31.207.68",
	})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(cfg.DNSServers) != 2 || cfg.DNSServers[0] != "31.31.207.68" {
		t.Fatalf("servers = %v", cfg.DNSServers)
	}
	ep, ok := customDoHEndpoint(cfg)
	if !ok {
		t.Fatal("custom endpoint not parsed")
	}
	if ep.host != "d.webshiftvpn.ru" || ep.path != "/dns-query" || ep.ip != "31.31.207.68" {
		t.Fatalf("endpoint = %+v", ep)
	}
	ep, ok = customDoHEndpoint(&Config{DoHURL: "http://bad.example/dns-query", DoHIP: "1.2.3.4"})
	if ok {
		t.Fatalf("http endpoint accepted: %+v", ep)
	}
}
