package baseengine

import "encoding/json"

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
