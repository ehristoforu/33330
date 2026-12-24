package baseengine

import (
	"net/netip"
	"testing"
	"time"
)

func TestPreferredTrackerPromotion(t *testing.T) {
	now := time.Unix(1_700_000_000, 0)
	p := newPreferredTracker()
	p.now = func() time.Time { return now }
	if _, ok := p.lookup(); ok {
		t.Fatal("nothing promoted initially")
	}
	if promoted, changed := p.recordWin(2); promoted || changed {
		t.Fatal("single win must not promote")
	}
	if promoted, changed := p.recordWin(2); !promoted || !changed {
		t.Fatal("second consecutive win must promote")
	}
	if id, ok := p.lookup(); !ok || id != 2 {
		t.Fatalf("lookup = %d %v", id, ok)
	}
	if promoted, changed := p.recordWin(2); !promoted || changed {
		t.Fatal("repeat win must not report change")
	}
	if promoted, changed := p.recordWin(3); promoted || changed {
		t.Fatal("switch needs two wins")
	}
	if promoted, changed := p.recordWin(3); !promoted || !changed {
		t.Fatal("new streak must promote")
	}
	if id, _ := p.lookup(); id != 3 {
		t.Fatalf("promoted = %d", id)
	}
	if !p.demote(3) {
		t.Fatal("demote failed")
	}
	if _, ok := p.lookup(); ok {
		t.Fatal("demoted group must not be returned")
	}
	p.recordWin(2)
	p.recordWin(2)
	now = now.Add(preferredGroupTTL + time.Second)
	if _, ok := p.lookup(); ok {
		t.Fatal("expired promotion must be dropped")
	}
	if promoted, _ := p.recordWin(0); promoted {
		t.Fatal("group id 0 must not promote")
	}
}

func TestHostCacheParentFallback(t *testing.T) {
	e := NewEngine(&Config{HostCache: true, CacheTTL: 60})
	e.hostCachePut("sub.example.com", 7)
	if id, ok := e.hostCacheGet("a.sub.example.com"); !ok || id != 7 {
		t.Fatalf("parent fallback = %d %v", id, ok)
	}
	if _, ok := e.hostCacheGet("a.example.com"); ok {
		t.Fatal("unrelated parent must miss")
	}
	e.hostCachePut("other.example.com", 3)
	if id, ok := e.hostCacheGet("other.example.com"); !ok || id != 3 {
		t.Fatalf("exact hit = %d %v", id, ok)
	}
}

func TestSelectTCPGroupUsesPromoted(t *testing.T) {
	cfg := &Config{
		HostCache: true,
		CacheTTL:  60,
		Groups:    []*Group{newGroup(1), newGroup(2)},
	}
	cfg.Groups[0].Comment = "first"
	cfg.Groups[1].Comment = "second"
	e := NewEngine(cfg)
	e.preferred.recordWin(2)
	e.preferred.recordWin(2)
	g := e.selectTCPGroup(netip.MustParseAddr("1.2.3.4"), 443, defaultFakeTLS, "example.com", map[int]bool{}, 0)
	if g == nil || g.ID != 2 {
		t.Fatalf("promoted group not selected: %+v", g)
	}
}

func TestSelectTCPGroupPrefersHostCacheOverPromoted(t *testing.T) {
	cfg := &Config{
		HostCache: true,
		CacheTTL:  60,
		Groups:    []*Group{newGroup(1), newGroup(2)},
	}
	e := NewEngine(cfg)
	e.hostCachePut("example.com", 1)
	e.preferred.recordWin(2)
	e.preferred.recordWin(2)
	g := e.selectTCPGroup(netip.MustParseAddr("1.2.3.4"), 443, defaultFakeTLS, "example.com", map[int]bool{}, 0)
	if g == nil || g.ID != 1 {
		t.Fatalf("host cache group not selected: %+v", g)
	}
}
