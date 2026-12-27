package baseengine

import (
	"context"
	"encoding/binary"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"
)

type dnsCacheEntry struct {
	resp    []byte
	expires time.Time
}

type dnsResolver struct {
	cfg            *Config
	e              *Engine
	upstreams      []string
	mu             sync.Mutex
	cache          map[string]dnsCacheEntry
	dohMu          sync.Mutex
	dohDead        map[string]time.Time
	logMu          sync.Mutex
	lastLog        time.Time
	youtubeDohOnce sync.Once
	generalDohOnce sync.Once
	hostMu         sync.Mutex
	hostIPs        map[string]hostIPEntry
	pinMu          sync.Mutex
	pinnedMedia    map[string]dnsPinEntry
	degradedMedia  map[netip.Addr]time.Time
	ftMu           sync.Mutex
	ftCache        map[string]dnsCacheEntry
}

type dnsPinEntry struct {
	ip     netip.Addr
	expire time.Time
}

type hostIPEntry struct {
	ips    []netip.Addr
	expire time.Time
}

var publicDNS = []string{"1.1.1.1:53", "8.8.8.8:53", "77.88.8.8:53", "9.9.9.9:53"}

func newDNSResolver(cfg *Config, e *Engine) *dnsResolver {
	var list []string
	seen := make(map[string]bool)
	add := func(s string) {
		s = normalizeDNSServer(s)
		if s == "" || seen[s] || isLoopbackDNS(s) || strings.HasPrefix(s, "198.18.") {
			return
		}
		seen[s] = true
		list = append(list, s)
	}
	for _, s := range cfg.DNSServers {
		add(s)
	}
	for _, s := range publicDNS {
		add(s)
	}
	if len(list) == 0 {
		list = append(list, publicDNS...)
	}
	return &dnsResolver{
		cfg:           cfg,
		e:             e,
		upstreams:     list,
		cache:         make(map[string]dnsCacheEntry),
		dohDead:       make(map[string]time.Time),
		hostIPs:       make(map[string]hostIPEntry),
		pinnedMedia:   make(map[string]dnsPinEntry),
		degradedMedia: make(map[netip.Addr]time.Time),
		ftCache:       make(map[string]dnsCacheEntry),
	}
}

func normalizeDNSServer(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	if strings.HasPrefix(s, "[") {
		if strings.Contains(s, "]:") {
			return s
		}
		return strings.Trim(s, "[]") + ":53"
	}
	if strings.Count(s, ":") > 1 {
		return "[" + s + "]:53"
	}
	if !strings.Contains(s, ":") {
		return s + ":53"
	}
	return s
}

func isLoopbackDNS(s string) bool {
	host, _, err := net.SplitHostPort(s)
	if err != nil {
		host = strings.Trim(s, "[]")
	}
	host = strings.Trim(host, "[]")
	return host == "127.0.0.1" || host == "::1" || strings.EqualFold(host, "localhost")
}

func (d *dnsResolver) logLimited(format string, args ...any) {
	d.logMu.Lock()
	if time.Since(d.lastLog) < 5*time.Second {
		d.logMu.Unlock()
		return
	}
	d.lastLog = time.Now()
	d.logMu.Unlock()
	d.e.logf(format, args...)
}

func (d *dnsResolver) cacheKey(query []byte) string {
	if len(query) <= 2 {
		return ""
	}
	return string(query[2:])
}

func suppressQTypeFor(cfg *Config, qtype uint16) bool {
	suppressAAAA := cfg == nil || !cfg.IPv6
	switch qtype {
	case 28:
		return suppressAAAA
	case 64, 65:
		return suppressAAAA || cfgHasDropQuic(cfg)
	}
	return false
}

func cfgHasDropQuic(cfg *Config) bool {
	if cfg == nil {
		return false
	}
	for _, g := range cfg.Groups {
		if g != nil && g.DropQuic {
			return true
		}
	}
	return false
}

func (d *dnsResolver) suppressQType(qtype uint16) bool {
	return suppressQTypeFor(d.cfg, qtype)
}

func (d *dnsResolver) handleQuery(src netip.Addr, srcPort uint16, dst netip.Addr, dstPort uint16, payload []byte, write func([]byte)) {
	if len(payload) < 12 {
		return
	}
	if q, ok := parseDNSQuestion(payload); ok && q.qtype == 1 && isYouTubeEcosystem(q.name) &&
		d.e != nil && !d.e.youtubeProxyIP().IsValid() {
		d.e.triggerYouTubeRescue()
	}
	if resp, ok := d.smartSynth(payload); ok {
		d.e.stats.smartSynth()
		if q, qok := parseDNSQuestion(payload); qok && q.qtype == 1 {
			d.e.rememberDomainRuleIPs(q.name, resp)
		}
		if d.e.warpRouter() != nil {
			d.e.warpRouter().noteDNSResponse(payload, resp)
		}
		if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
			write(pkt)
		}
		return
	}
	if q, ok := parseDNSQuestion(payload); ok && d.suppressQType(q.qtype) {
		d.e.stats.dnsSuppress()
		if resp := synthesizeDNSReply(payload, q, 0, nil); resp != nil {
			if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
				write(pkt)
			}
		}
		return
	}
	key := d.cacheKey(payload)
	if key != "" {
		d.mu.Lock()
		entry, ok := d.cache[key]
		d.mu.Unlock()
		if ok && time.Now().Before(entry.expires) {
			resp := append([]byte(nil), entry.resp...)
			copy(resp[:2], payload[:2])
			if q, qok := parseDNSQuestion(payload); qok && q.qtype == 1 {
				if isYouTubeEcosystem(q.name) {
					if _, changed := d.filterDegradedMedia(resp); changed {
						d.e.stats.dnsFilterIP()
					}
					d.applyMediaPin(q.name, resp)
				}
				d.e.rememberDomainRuleIPs(q.name, resp)
			}
			if d.e.warpRouter() != nil {
				d.e.warpRouter().noteDNSResponse(payload, resp)
			}
			if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
				write(pkt)
			}
			return
		}
	}
	query := append([]byte(nil), payload...)
	go func() {
		resp, err := d.resolveProcessed(query)
		if err != nil || len(resp) < 12 {
			resp = dnsServfail(query)
		} else {
			if d.e.warpRouter() != nil {
				d.e.warpRouter().noteDNSResponse(query, resp)
			}
		}
		if err == nil {
			if q, qok := parseDNSQuestion(query); qok && q.qtype == 1 {
				d.e.rememberDomainRuleIPs(q.name, resp)
				if isSpecificGooglevideoNode(q.name) {
					d.e.recordGGCHost(q.name)
				}
			}
		}
		if err == nil && key != "" && len(resp) >= 12 && resp[3]&0x0f == 0 && binary.BigEndian.Uint16(resp[6:8]) > 0 {
			ttl := dnsMinTTL(resp)
			if ttl > 300*time.Second {
				ttl = 300 * time.Second
			}
			if ttl > 0 {
				d.mu.Lock()
				if len(d.cache) > 512 {
					d.cache = make(map[string]dnsCacheEntry)
				}
				d.cache[key] = dnsCacheEntry{resp: append([]byte(nil), resp...), expires: time.Now().Add(ttl)}
				d.mu.Unlock()
			}
		}
		if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
			write(pkt)
		}
	}()
}

func (d *dnsResolver) resolveProcessed(query []byte) ([]byte, error) {
	q, ok := parseDNSQuestion(query)
	if ok && q.qtype == 1 && isYouTubeEcosystem(q.name) &&
		d.e != nil && !d.e.youtubeProxyIP().IsValid() {
		d.e.triggerYouTubeRescue()
	}
	if ok && isDDRorDoHCanary(q.name) {
		if resp := synthesizeDNSReply(query, q, 3, nil); resp != nil {
			return resp, nil
		}
	}
	if resp, synth := d.smartSynth(query); synth {
		d.e.stats.smartSynth()
		return resp, nil
	}
	if ok && d.suppressQType(q.qtype) {
		if resp := synthesizeDNSReply(query, q, 0, nil); resp != nil {
			return resp, nil
		}
	}
	resp, err := d.resolveEncrypted(query, q, ok)
	if err != nil {
		if d.cfg.DNSNoFallback {
			d.e.stats.dnsFail()
			return nil, err
		}
		d.e.stats.dnsFallbackHit()
		d.logLimited("DNS: шифрованный резолвер не отвечает (%s), резерв UDP", err.Error())
		resp, err = d.resolveRaw(query)
		if err != nil {
			d.e.stats.dnsFail()
			return nil, err
		}
	} else {
		d.e.stats.dohQuery()
		if ok && q.qtype == 1 && isYouTubeEcosystem(q.name) {
			d.youtubeDohOnce.Do(func() {
				d.e.logf("DNS: шифрованный резолвер активен · YouTube — чистый пул")
			})
		} else {
			d.generalDohOnce.Do(func() { d.e.logf("DNS: шифрованный резолвер активен · пул DoH") })
		}
	}
	if ok && q.qtype == 1 && isYouTubeEcosystem(q.name) {
		d.e.stats.youtubeDNS()
		if isSpecificGooglevideoNode(q.name) && allAddrsThrottled(ipv4AddrsFromResp(resp)) {
			if extra := d.resolveDiverseIPv4(q.name); len(extra) > 0 {
				if merged, ok := appendIPv4Answers(resp, extra); ok {
					resp = merged
					d.e.stats.dnsFilterIP()
				}
			}
		}
		if _, changed := d.filterDegradedMedia(resp); changed {
			d.e.stats.dnsFilterIP()
		}
		d.pinMediaHost(q.name, resp)
		d.applyMediaPin(q.name, resp)
	}
	if ok && q.qtype == 1 && isAISmartDNSDomain(q.name) && d.e != nil && d.e.aiHealth != nil {
		if filtered, changed := d.e.filterDeadAIAnswers(resp); changed {
			resp = filtered
			d.e.stats.aiProxyDeadDrop()
		}
	}
	return resp, nil
}

func (d *dnsResolver) resolveEncrypted(query []byte, q dnsQuestion, hasQuestion bool) ([]byte, error) {
	if hasQuestion && q.qtype == 1 && isYouTubeEcosystem(q.name) && !isSpecificGooglevideoNode(q.name) {
		resp, err := d.raceDoH(d.e.ctx, query, dohYoutubeCleanEU, 2200*time.Millisecond)
		if err == nil && len(resp) >= 12 {
			if allIPv4Throttled(resp) {
				altCtx, cancel := context.WithTimeout(d.e.ctx, 800*time.Millisecond)
				alt, altErr := d.raceDoH(altCtx, query, dohYouTubeAltPool, 650*time.Millisecond)
				cancel()
				if altErr == nil && hasCleanIPv4(alt) {
					d.e.stats.dnsFilterIP()
					return alt, nil
				}
			}
			return resp, nil
		}
	}
	if hasQuestion && isRussianDomesticDomain(q.name) {
		if resp, err := d.raceDoH(d.e.ctx, query, dohRuPool, 2200*time.Millisecond); err == nil {
			return resp, nil
		}
	}
	if ep, ok := customDoHEndpoint(d.cfg); ok && !d.isDoHPenalized(ep) {
		if resp, err := d.raceDoH(d.e.ctx, query, []dohEndpoint{ep}, 1500*time.Millisecond); err == nil {
			return resp, nil
		}
	}
	resp, err := d.raceDoH(d.e.ctx, query, dohGeneralPool, 2200*time.Millisecond)
	if err == nil {
		return resp, nil
	}
	if dotResp, dotErr := d.raceDoT(d.e.ctx, query); dotErr == nil && len(dotResp) >= 12 {
		return dotResp, nil
	}
	d.e.stats.dohFail()
	return nil, err
}
