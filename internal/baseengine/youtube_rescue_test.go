package baseengine

import (
	"encoding/binary"
	"net/netip"
	"testing"
)

func TestYouTubeCatalogMatchesSmartDNS(t *testing.T) {
	if len(youtubeProxyCatalog) != 3 {
		t.Fatalf("catalog size = %d", len(youtubeProxyCatalog))
	}
	hosts := map[string]bool{}
	for _, src := range youtubeProxyCatalog {
		hosts[src.host] = true
		if src.path != "/dns-query" || src.dohPort != 443 || src.dotPort != 853 {
			t.Fatalf("bad source: %+v", src)
		}
	}
	for _, want := range []string{"tamaev-gifts.xyz", "dns.wlrus.cfd", "dns.comss.one"} {
		if !hosts[want] {
			t.Fatalf("missing resolver %s", want)
		}
	}
}

func TestYouTubeSmartSynthSuppressesAAAA(t *testing.T) {
	cfg := defaultConfig()
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	d := newDNSResolver(cfg, e)
	q := buildDNSQuery("www.youtube.com")
	binary.BigEndian.PutUint16(q[len(q)-4:len(q)-2], 28)
	resp, ok := d.smartSynth(q)
	if !ok || len(resp) < 12 {
		t.Fatal("youtube AAAA must be NODATA synth")
	}
	if binary.BigEndian.Uint16(resp[6:8]) != 0 || resp[3]&0x0f != 0 {
		t.Fatalf("unexpected AAAA synth: %x", resp)
	}
}

func TestInvalidateYouTubeProxyMasksConfig(t *testing.T) {
	ip := netip.MustParseAddr("203.0.113.10")
	e := NewEngine(&Config{YouTubeProxyIP: ip})
	if e.youtubeProxyIP() != ip {
		t.Fatal("config proxy expected")
	}
	e.invalidateYouTubeProxy(ip)
	if e.youtubeProxyIP().IsValid() {
		t.Fatal("invalidated proxy must stay cleared")
	}
	if !e.proxyRecentlyFailed(ip) {
		t.Fatal("invalidated proxy must be penalized")
	}
	if rescueFallbackGroup() == nil {
		t.Fatal("fallback group must parse")
	}
}

func TestShouldResolveCleanGooglevideo(t *testing.T) {
	cur := netip.MustParseAddr("142.251.155.10")
	clean := netip.MustParseAddr("142.250.74.1")
	if !shouldResolveCleanVideo("rr1---sn-abc.googlevideo.com", cur, netip.Addr{}) {
		t.Fatal("throttled video host must resolve clean IP")
	}
	if shouldResolveCleanVideo("rr1---sn-abc.googlevideo.com", cur, clean) {
		t.Fatal("verified proxy must be kept")
	}
	if shouldResolveCleanVideo("www.youtube.com", cur, netip.Addr{}) {
		t.Fatal("non-googlevideo host must stay")
	}
	if shouldResolveCleanVideo("rr1---sn-abc.googlevideo.com", netip.Addr{}, netip.Addr{}) {
		t.Fatal("missing dial IP must stay empty")
	}
	if !isGooglevideoHost("googlevideo.com") || isGooglevideoHost("notgooglevideo.com") {
		t.Fatal("googlevideo suffix matcher")
	}
}
