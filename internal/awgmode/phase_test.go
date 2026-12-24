package awgmode

import (
	"path/filepath"
	"testing"
)

func TestSelectWarpPhase(t *testing.T) {
	d0 := SelectWarpPhase(0, Phase0Standard, 7)
	if d0.Phase != Phase0Standard {
		t.Fatalf("phase0 = %+v", d0)
	}
	d1 := SelectWarpPhase(0, Phase1STUNBurst, 7)
	if d1.Phase != Phase1STUNBurst || d1.DecoyCount < 6 || d1.DecoyCount > 9 || d1.DecoyTTL < 3 || d1.DecoyTTL > 4 || !d1.FreshSocket {
		t.Fatalf("phase1 cached = %+v", d1)
	}
	d1b := SelectWarpPhase(900, Phase0Standard, 7)
	if d1b.Phase != Phase1STUNBurst {
		t.Fatalf("phase1 timeout = %+v", d1b)
	}
	d2 := SelectWarpPhase(2000, Phase0Standard, 7)
	if d2.Phase != Phase2HTTP2TCPSlot || !d2.FreshSocket {
		t.Fatalf("phase2 = %+v", d2)
	}
}

func TestPhaseDecoyBurst(t *testing.T) {
	burst := BuildPhase1DecoyBurst(3, 42)
	if len(burst) != 6 {
		t.Fatalf("burst len = %d", len(burst))
	}
	for i, pkt := range burst {
		if len(pkt) < 64 || len(pkt) > 600 {
			t.Fatalf("pkt %d len = %d", i, len(pkt))
		}
		if pkt[4] != 0x21 || pkt[5] != 0x12 || pkt[6] != 0xA4 || pkt[7] != 0x42 {
			t.Fatalf("pkt %d not STUN", i)
		}
	}
	if len(BuildPhase1DecoyBurst(20, 1)) != 9 {
		t.Fatal("burst not capped")
	}
}

func TestPhaseCachePersistence(t *testing.T) {
	c := NewPhaseCache()
	if c.Get("wifi") != Phase0Standard {
		t.Fatal("empty cache should be phase0")
	}
	c.Record("WiFi", Phase1STUNBurst)
	if c.Get("wifi") != Phase1STUNBurst {
		t.Fatal("cache lookup failed")
	}
	path := filepath.Join(t.TempDir(), "phases.json")
	if err := c.SaveFile(path); err != nil {
		t.Fatalf("save: %v", err)
	}
	restored := NewPhaseCache()
	if err := restored.LoadFile(path); err != nil {
		t.Fatalf("load: %v", err)
	}
	if restored.Get("wifi") != Phase1STUNBurst {
		t.Fatal("restored cache mismatch")
	}
	restored.Record("", Phase2HTTP2TCPSlot)
	if restored.Get("") != Phase0Standard {
		t.Fatal("empty key must be ignored")
	}
	restored.Clear()
	if restored.Get("wifi") != Phase0Standard {
		t.Fatal("clear failed")
	}
}
