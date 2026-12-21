package baseengine

import (
	"encoding/json"
	"sync"
)

type GroupStat struct {
	ID      int    `json:"id"`
	Calls   uint64 `json:"calls"`
	Fails   uint64 `json:"fails"`
	Pri     int    `json:"pri"`
	Comment string `json:"comment"`
}

type StatsSnapshot struct {
	Running        bool        `json:"running"`
	Version        string      `json:"version"`
	TotalTCP       uint64      `json:"totalTcp"`
	TotalUDP       uint64      `json:"totalUdp"`
	TxBytes        uint64      `json:"txBytes"`
	RxBytes        uint64      `json:"rxBytes"`
	HostCacheCount uint64      `json:"hostCacheCount"`
	HostCacheHits  uint64      `json:"hostCacheHits"`
	AutoTTLHits    uint64      `json:"autoTtlHits"`
	Groups         []GroupStat `json:"groups"`
}

type Stats struct {
	mu            sync.Mutex
	cfg           *Config
	version       string
	totalTCP      uint64
	totalUDP      uint64
	txBytes       uint64
	rxBytes       uint64
	hostCacheHits uint64
	autoTTLHits   uint64
	calls         []uint64
	fails         []uint64
	pri           []int
	hostCacheSize func() uint64
}

func newStats(cfg *Config, version string) *Stats {
	n := len(cfg.Groups)
	return &Stats{
		cfg:     cfg,
		version: version,
		calls:   make([]uint64, n),
		fails:   make([]uint64, n),
		pri:     make([]int, n),
	}
}

func (s *Stats) tcpConn() {
	s.mu.Lock()
	s.totalTCP++
	s.mu.Unlock()
}

func (s *Stats) udpPacket() {
	s.mu.Lock()
	s.totalUDP++
	s.mu.Unlock()
}

func (s *Stats) groupCall(id int) {
	if id < 0 || id >= len(s.calls) {
		return
	}
	s.mu.Lock()
	s.calls[id]++
	s.mu.Unlock()
}

func (s *Stats) groupFail(id int) {
	if id < 0 || id >= len(s.fails) {
		return
	}
	s.mu.Lock()
	s.fails[id]++
	s.pri[id]++
	s.mu.Unlock()
}

func (s *Stats) addTx(n int) {
	if n <= 0 {
		return
	}
	s.mu.Lock()
	s.txBytes += uint64(n)
	s.mu.Unlock()
}

func (s *Stats) addRx(n int) {
	if n <= 0 {
		return
	}
	s.mu.Lock()
	s.rxBytes += uint64(n)
	s.mu.Unlock()
}

func (s *Stats) hostCacheHit() {
	s.mu.Lock()
	s.hostCacheHits++
	s.mu.Unlock()
}

func (s *Stats) autoTTLHit() {
	s.mu.Lock()
	s.autoTTLHits++
	s.mu.Unlock()
}

func (s *Stats) snapshot() StatsSnapshot {
	s.mu.Lock()
	defer s.mu.Unlock()
	groups := make([]GroupStat, len(s.cfg.Groups))
	for i, g := range s.cfg.Groups {
		var calls, fails uint64
		var pri int
		if i < len(s.calls) {
			calls = s.calls[i]
			fails = s.fails[i]
			pri = s.pri[i]
		}
		groups[i] = GroupStat{ID: g.ID, Calls: calls, Fails: fails, Pri: pri, Comment: g.Comment}
	}
	var cacheCount uint64
	if s.hostCacheSize != nil {
		cacheCount = s.hostCacheSize()
	}
	return StatsSnapshot{
		Running:        true,
		Version:        s.version,
		TotalTCP:       s.totalTCP,
		TotalUDP:       s.totalUDP,
		TxBytes:        s.txBytes,
		RxBytes:        s.rxBytes,
		HostCacheCount: cacheCount,
		HostCacheHits:  s.hostCacheHits,
		AutoTTLHits:    s.autoTTLHits,
		Groups:         groups,
	}
}

func (s *Stats) JSON() string {
	b, err := json.Marshal(s.snapshot())
	if err != nil {
		return "{}"
	}
	return string(b)
}
