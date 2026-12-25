package baseengine

import (
	"strconv"
	"strings"
	"time"
)

type FullTunnelDNSDecision int

const (
	FTResolveLocally FullTunnelDNSDecision = iota
	FTSynthesize
	FTForwardViaWarp
)

const fullTunnelCacheTTL = 300 * time.Second
const fullTunnelCacheMax = 512

var ddrCanaryNames = []string{
	"use-application-dns.net",
	"mask.icloud.com",
	"mask-h2.icloud.com",
	"dns.msftncsi.com",
	"resolver.arpa",
	"_dns.resolver.arpa",
}

func isDDRorDoHCanary(host string) bool {
	h := normalizeHostASCII(host)
	return strings.HasSuffix(h, ".resolver.arpa") || matchesAnySuffix(h, ddrCanaryNames)
}

func (d *dnsResolver) classifyFullTunnelDNS(query []byte) (FullTunnelDNSDecision, []byte) {
	q, ok := parseDNSQuestion(query)
	if !ok {
		return FTResolveLocally, nil
	}
	if isDDRorDoHCanary(q.name) {
		return FTSynthesize, synthesizeDNSReply(query, q, 3, nil)
	}
	if d.suppressQType(q.qtype) {
		return FTSynthesize, synthesizeDNSReply(query, q, 0, nil)
	}
	if isAISmartDNSDomain(q.name) || isGameSmartDNSDomain(q.name) {
		return FTResolveLocally, nil
	}
	if action, has := d.e.domainRuleAction(q.name); has && action == "direct" {
		return FTResolveLocally, nil
	}
	if d.cfg != nil && matchesAnySuffix(normalizeHostASCII(q.name), d.cfg.DirectDomains) {
		return FTResolveLocally, nil
	}
	if cached, ok := d.lookupFullTunnelCache(q.name, q.qtype); ok {
		copy(cached[:2], query[:2])
		d.e.stats.fullTunnelDNSCacheHit()
		return FTSynthesize, cached
	}
	return FTForwardViaWarp, nil
}

func (d *dnsResolver) lookupFullTunnelCache(qname string, qtype uint16) ([]byte, bool) {
	key := fullTunnelCacheKey(qname, qtype)
	now := time.Now()
	d.ftMu.Lock()
	defer d.ftMu.Unlock()
	entry, ok := d.ftCache[key]
	if !ok {
		return nil, false
	}
	if !now.Before(entry.expires) {
		delete(d.ftCache, key)
		return nil, false
	}
	return append([]byte(nil), entry.resp...), true
}

func fullTunnelCacheKey(qname string, qtype uint16) string {
	return normalizeHostASCII(qname) + "|" + strconv.Itoa(int(qtype))
}

func (d *dnsResolver) recordFullTunnelReply(reply []byte) {
	if len(reply) < 12 || len(reply) > 65535 {
		return
	}
	if reply[2]&0x80 == 0 {
		return
	}
	rcode := reply[3] & 0x0f
	if rcode == 1 || rcode == 2 || rcode == 5 {
		return
	}
	qview := append([]byte(nil), reply...)
	qview[2] &^= 0x80
	q, ok := parseDNSQuestion(qview)
	if !ok {
		return
	}
	ttl := dnsMinTTL(reply)
	if ttl <= 0 || ttl > fullTunnelCacheTTL {
		ttl = fullTunnelCacheTTL
	}
	key := fullTunnelCacheKey(q.name, q.qtype)
	now := time.Now()
	d.ftMu.Lock()
	if d.ftCache == nil {
		d.ftCache = make(map[string]dnsCacheEntry)
	}
	if len(d.ftCache) >= fullTunnelCacheMax {
		for k, e := range d.ftCache {
			if !now.Before(e.expires) {
				delete(d.ftCache, k)
			}
		}
		if len(d.ftCache) >= fullTunnelCacheMax {
			d.ftCache = make(map[string]dnsCacheEntry)
		}
	}
	d.ftCache[key] = dnsCacheEntry{resp: append([]byte(nil), reply...), expires: now.Add(ttl)}
	d.ftMu.Unlock()
}
