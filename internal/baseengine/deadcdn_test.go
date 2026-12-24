package baseengine

import (
	"net/netip"
	"testing"
	"time"
)

func TestVideoCDNClusterKey(t *testing.T) {
	cases := map[string]string{
		"rr1---sn-abc.googlevideo.com": "sn-abc",
		"rr5---sn-abc.googlevideo.com": "sn-abc",
		"rr1---sn-xyz.googlevideo.com": "sn-xyz",
		"redirector.googlevideo.com":   "gv-redirector",
		"i.ytimg.com":                  "i.ytimg.com",
		"example.com":                  "",
		"":                             "",
	}
	for host, want := range cases {
		if got := videoCDNCluster(host); got != want {
			t.Fatalf("cluster(%q) = %q, want %q", host, got, want)
		}
	}
}

func TestDeadCDNTrackerMarksWholeCluster(t *testing.T) {
	d := newDeadCDNTracker()
	now := time.Unix(1_700_000_000, 0)
	if !d.mark("rr1---sn-abc.googlevideo.com", now) {
		t.Fatal("mark rejected")
	}
	if !d.dead("rr5---sn-abc.googlevideo.com", now.Add(time.Minute)) {
		t.Fatal("cluster sibling must be dead")
	}
	if d.dead("rr1---sn-xyz.googlevideo.com", now.Add(time.Minute)) {
		t.Fatal("other cluster must stay healthy")
	}
	if d.dead("rr1---sn-abc.googlevideo.com", now.Add(deadCDNTTL+time.Second)) {
		t.Fatal("dead entry must expire")
	}
	d.mark("rr1---sn-abc.googlevideo.com", now)
	d.clear("rr1---sn-abc.googlevideo.com")
	if d.dead("rr5---sn-abc.googlevideo.com", now.Add(time.Minute)) {
		t.Fatal("clear must drop cluster")
	}
}

func TestDeadCDNCapAndEngineHelper(t *testing.T) {
	d := newDeadCDNTracker()
	now := time.Unix(1_700_000_000, 0)
	for i := 0; i < deadCDNMax+10; i++ {
		host := "rr1---sn-c" + itoaSmall(i) + ".googlevideo.com"
		d.mark(host, now)
	}
	if d.size() > deadCDNMax {
		t.Fatalf("size = %d, max %d", d.size(), deadCDNMax)
	}
	e := &Engine{deadCDN: newDeadCDNTracker()}
	e.markDeadCDN("rr1---sn-abc.googlevideo.com")
	if !e.deadCDNHost("rr2---sn-abc.googlevideo.com") {
		t.Fatal("engine helper must see cluster dead")
	}
	if e.deadCDNHost("example.com") {
		t.Fatal("non-CDN host must not be dead")
	}
}

func TestDeadCDNForcesWarpRoute(t *testing.T) {
	e := &Engine{deadCDN: newDeadCDNTracker()}
	r := &warpRouter{e: e, warpIPs: map[netip.Addr]time.Time{}, youtube: false}
	if got := r.routeHost("rr1---sn-abc.googlevideo.com"); got != routeNone {
		t.Fatalf("healthy route = %v", got)
	}
	e.markDeadCDN("rr1---sn-abc.googlevideo.com")
	if got := r.routeHost("rr4---sn-abc.googlevideo.com"); got != routeWarp {
		t.Fatalf("dead cluster route = %v", got)
	}
}
