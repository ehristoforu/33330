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
	ActiveTCP      uint64      `json:"activeTcp"`
	TotalUDP       uint64      `json:"totalUdp"`
	TxBytes        uint64      `json:"txBytes"`
	RxBytes        uint64      `json:"rxBytes"`
	HostCacheCount uint64      `json:"hostCacheCount"`
	HostCacheHits  uint64      `json:"hostCacheHits"`
	AutoTTLHits    uint64      `json:"autoTtlHits"`
	DohQueries     uint64      `json:"dohQueries"`
	DohFails       uint64      `json:"dohFails"`
	DnsFallback    uint64      `json:"dnsFallback"`
	DnsFails       uint64      `json:"dnsFails"`
	DnsSuppressed  uint64      `json:"dnsSuppressed"`
	DnsFiltered    uint64      `json:"dnsFiltered"`
	YoutubeDns     uint64      `json:"youtubeDns"`
	SmartSynths    uint64      `json:"smartSynths"`
	AIProxyDead    uint64      `json:"aiProxyDead"`
	DiverseDNS     uint64      `json:"diverseDns"`
	FullTunnelHits uint64      `json:"fullTunnelDnsCache"`
	ObservedGGC    uint64      `json:"observedGgc"`
	QuicDropped    uint64      `json:"quicDropped"`
	CascadeFails   uint64      `json:"cascadeFails"`
	Throttled16KB  uint64      `json:"throttled16Kb"`
	ZeroEOF        uint64      `json:"zeroEof"`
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
	activeTCP     uint64
	dohQueries    uint64
	dohFails      uint64
	dnsFallback   uint64
	dnsFails      uint64
	dnsSuppressed uint64
	dnsFiltered   uint64
	youtubeDns    uint64
	smartSynths   uint64
	aiProxyDead   uint64
	diverseDns    uint64
	fullTunnelHit uint64
	ggcCount      func() uint64
	quicDropped   uint64
	cascadeFails  uint64
	throttled16k  uint64
	zeroEof       uint64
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
	s.activeTCP++
	s.mu.Unlock()
}

func (s *Stats) tcpDone() {
	s.mu.Lock()
	if s.activeTCP > 0 {
		s.activeTCP--
	}
	s.mu.Unlock()
}

func (s *Stats) dohQuery() {
	s.mu.Lock()
	s.dohQueries++
	s.mu.Unlock()
}

func (s *Stats) dohFail() {
	s.mu.Lock()
	s.dohFails++
	s.mu.Unlock()
}

func (s *Stats) dnsFallbackHit() {
	s.mu.Lock()
	s.dnsFallback++
	s.mu.Unlock()
}

func (s *Stats) dnsFail() {
	s.mu.Lock()
	s.dnsFails++
	s.mu.Unlock()
}

func (s *Stats) dnsSuppress() {
	s.mu.Lock()
	s.dnsSuppressed++
	s.mu.Unlock()
}

func (s *Stats) dnsFilterIP() {
	s.mu.Lock()
	s.dnsFiltered++
	s.mu.Unlock()
}

func (s *Stats) youtubeDNS() {
	s.mu.Lock()
	s.youtubeDns++
	s.mu.Unlock()
}

func (s *Stats) smartSynth() {
	s.mu.Lock()
	s.smartSynths++
	s.mu.Unlock()
}

func (s *Stats) aiProxyDeadDrop() {
	s.mu.Lock()
	s.aiProxyDead++
	s.mu.Unlock()
}

func (s *Stats) diverseDNS() {
	s.mu.Lock()
	s.diverseDns++
	s.mu.Unlock()
}

func (s *Stats) fullTunnelDNSCacheHit() {
	s.mu.Lock()
	s.fullTunnelHit++
	s.mu.Unlock()
}

func (s *Stats) quicDrop() {
	s.mu.Lock()
	s.quicDropped++
	s.mu.Unlock()
}

func (s *Stats) cascadeFail() {
	s.mu.Lock()
	s.cascadeFails++
	s.mu.Unlock()
}

func (s *Stats) throttled16KB() {
	s.mu.Lock()
	s.throttled16k++
	s.mu.Unlock()
}

func (s *Stats) zeroEOFCounter() {
	s.mu.Lock()
	s.zeroEof++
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
	var ggcCount uint64
	if s.ggcCount != nil {
		ggcCount = s.ggcCount()
	}
	return StatsSnapshot{
		Running:        true,
		Version:        s.version,
		TotalTCP:       s.totalTCP,
		ActiveTCP:      s.activeTCP,
		TotalUDP:       s.totalUDP,
		TxBytes:        s.txBytes,
		RxBytes:        s.rxBytes,
		HostCacheCount: cacheCount,
		HostCacheHits:  s.hostCacheHits,
		AutoTTLHits:    s.autoTTLHits,
		DohQueries:     s.dohQueries,
		DohFails:       s.dohFails,
		DnsFallback:    s.dnsFallback,
		DnsFails:       s.dnsFails,
		DnsSuppressed:  s.dnsSuppressed,
		DnsFiltered:    s.dnsFiltered,
		YoutubeDns:     s.youtubeDns,
		SmartSynths:    s.smartSynths,
		AIProxyDead:    s.aiProxyDead,
		DiverseDNS:     s.diverseDns,
		FullTunnelHits: s.fullTunnelHit,
		ObservedGGC:    ggcCount,
		QuicDropped:    s.quicDropped,
		CascadeFails:   s.cascadeFails,
		Throttled16KB:  s.throttled16k,
		ZeroEOF:        s.zeroEof,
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
