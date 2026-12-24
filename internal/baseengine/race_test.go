package baseengine

import (
	"net/netip"
	"testing"
)

func TestRaceCandidatesFilter(t *testing.T) {
	cfg, err := ParseConfig([]string{"--race-groups"})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if !cfg.RaceGroups {
		t.Fatal("race flag not set")
	}
	safe := newGroup(1)
	safe.Parts = []Part{{Mode: PartSplit, Pos: 1}}
	fake := newGroup(2)
	fake.Parts = []Part{{Mode: PartFake, Pos: -1}}
	oob := newGroup(3)
	oob.Parts = []Part{{Mode: PartOOB, Pos: 1}}
	hfs := newGroup(4)
	hfs.HostFakeSplit = true
	cfg.Groups = []*Group{safe, fake, oob, hfs}
	e := &Engine{cfg: cfg, stats: newStats(cfg, Version), hosts: make(map[string]hostCacheEntry)}
	buf := []byte("GET / HTTP/1.1\r\nHost: example.com\r\n\r\n")
	got := e.raceCandidates(netip.MustParseAddr("1.1.1.1"), 80, buf, "example.com")
	if len(got) != 1 || got[0].ID != 1 {
		t.Fatalf("candidates = %+v", got)
	}
	if canRaceGroup(fake) || canRaceGroup(oob) || canRaceGroup(hfs) || !canRaceGroup(safe) {
		t.Fatal("canRaceGroup mismatch")
	}
	cfg.RaceGroups = false
	if got := e.raceCandidates(netip.MustParseAddr("1.1.1.1"), 80, buf, "example.com"); got != nil {
		t.Fatal("race must be disabled")
	}
	if e.raceConnect(nil, targetAddr{Host: "example.com", Port: 80}, buf, "example.com") {
		t.Fatal("raceConnect without flag must be false")
	}
}
