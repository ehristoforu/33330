package baseengine

import (
	"net/netip"
	"time"
)

func (d *dnsResolver) smartSynthesize(query []byte, q dnsQuestion) ([]byte, bool) {
	name := normalizeHostASCII(q.name)
	if d.e != nil && isYouTubeEcosystem(name) {
		if q.qtype == 1 {
			if proxy := d.e.youtubeProxyIP(); proxy.IsValid() && proxy.Is4() {
				ip := proxy.Unmap().As4()
				resp := synthesizeDNSReply(query, q, 0, ip[:])
				if resp == nil {
					return nil, false
				}
				return resp, true
			}
			return nil, false
		}
		if q.qtype == 28 || q.qtype == 64 || q.qtype == 65 {
			resp := synthesizeDNSReply(query, q, 0, nil)
			return resp, resp != nil
		}
		return nil, false
	}
	if q.qtype != 1 {
		return nil, false
	}
	var target netip.Addr
	switch {
	case d.cfg.AIDNSIP.IsValid() && isAISmartDNSDomain(name):
		if d.e != nil && d.e.aiProxyDead(d.cfg.AIDNSIP) {
			return nil, false
		}
		target = d.cfg.AIDNSIP
	case d.cfg.GameDNSIP.IsValid() && isGameSmartDNSDomain(name):
		target = d.cfg.GameDNSIP
	default:
		return nil, false
	}
	ip := target.Unmap().As4()
	resp := synthesizeDNSReply(query, q, 0, ip[:])
	if resp == nil {
		return nil, false
	}
	return resp, true
}

func (d *dnsResolver) synthOrForward(query []byte) ([]byte, bool) {
	q, ok := parseDNSQuestion(query)
	if !ok {
		return nil, false
	}
	resp, ok := d.smartSynthesize(query, q)
	return resp, ok
}

func (d *dnsResolver) smartSynth(query []byte) ([]byte, bool) {
	return d.synthOrForward(query)
}

func (d *dnsResolver) pinMediaHost(host string, resp []byte) {
	name := normalizeHostASCII(host)
	if !isYouTubeEcosystem(name) || !isSpecificGooglevideoNode(name) {
		return
	}
	now := time.Now()
	d.pinMu.Lock()
	defer d.pinMu.Unlock()
	if entry, ok := d.pinnedMedia[name]; ok {
		if now.Before(entry.expire) {
			if until, marked := d.degradedMedia[entry.ip]; !marked || !now.Before(until) {
				return
			}
		}
		delete(d.pinnedMedia, name)
	}
	answers := extractIPv4Answers(resp)
	pick := [4]byte{}
	found := false
	for _, raw := range answers {
		ip := netip.AddrFrom4(raw)
		if until, marked := d.degradedMedia[ip]; marked && now.Before(until) {
			continue
		}
		if !isRUThrottledGFE(raw) {
			pick = raw
			found = true
			break
		}
		if !found {
			pick = raw
			found = true
		}
	}
	if !found {
		return
	}
	if len(d.pinnedMedia) > 256 {
		d.pinnedMedia = make(map[string]dnsPinEntry)
	}
	d.pinnedMedia[name] = dnsPinEntry{ip: netip.AddrFrom4(pick), expire: now.Add(300 * time.Second)}
}

func (d *dnsResolver) applyMediaPin(host string, resp []byte) bool {
	name := normalizeHostASCII(host)
	if !isYouTubeEcosystem(name) || !isSpecificGooglevideoNode(name) {
		return false
	}
	now := time.Now()
	d.pinMu.Lock()
	entry, ok := d.pinnedMedia[name]
	if ok && !now.Before(entry.expire) {
		delete(d.pinnedMedia, name)
		ok = false
	}
	if ok {
		if until, marked := d.degradedMedia[entry.ip]; marked && now.Before(until) {
			delete(d.pinnedMedia, name)
			ok = false
		}
	}
	d.pinMu.Unlock()
	if !ok || !entry.ip.Is4() {
		return false
	}
	return moveIPv4First(resp, entry.ip.As4())
}

func moveIPv4First(resp []byte, target [4]byte) bool {
	offsets := ipv4RDATAOffsets(resp)
	if len(offsets) == 0 {
		return false
	}
	for _, off := range offsets {
		ip := [4]byte{resp[off], resp[off+1], resp[off+2], resp[off+3]}
		if ip == target {
			if off == offsets[0] {
				return false
			}
			swapFirstIPv4Answer(resp, off, offsets)
			return true
		}
	}
	return false
}
