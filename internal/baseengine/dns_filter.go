package baseengine

import (
	"encoding/binary"
	"net/netip"
	"time"
)

const degradedMediaTTL = 180 * time.Second

func (d *dnsResolver) markMediaDegraded(ip netip.Addr) {
	if !ip.IsValid() {
		return
	}
	ip = ip.Unmap()
	if !ip.Is4() || ip.IsLoopback() || ip.IsPrivate() || ip.IsUnspecified() {
		return
	}
	d.pinMu.Lock()
	if len(d.degradedMedia) > 512 {
		d.degradedMedia = make(map[netip.Addr]time.Time)
	}
	d.degradedMedia[ip] = time.Now().Add(degradedMediaTTL)
	for name, pin := range d.pinnedMedia {
		if pin.ip == ip {
			delete(d.pinnedMedia, name)
		}
	}
	d.pinMu.Unlock()
	d.purgeMediaCacheForIP(ip)
}

func (d *dnsResolver) purgeMediaCacheForIP(ip netip.Addr) {
	d.mu.Lock()
	defer d.mu.Unlock()
	for key, entry := range d.cache {
		if len(entry.resp) < 12 {
			continue
		}
		name, next, ok := decodeDNSName(entry.resp, 12)
		if !ok || next+4 > len(entry.resp) {
			continue
		}
		qtype := binary.BigEndian.Uint16(entry.resp[next : next+2])
		if qtype != 1 || !isYouTubeEcosystem(normalizeHostASCII(name)) {
			continue
		}
		answers := extractIPv4Answers(entry.resp)
		if len(answers) > 0 && netip.AddrFrom4(answers[0]) == ip {
			delete(d.cache, key)
		}
	}
}

func (d *dnsResolver) clearMediaDegraded(ip netip.Addr) {
	if !ip.IsValid() {
		return
	}
	d.pinMu.Lock()
	delete(d.degradedMedia, ip.Unmap())
	d.pinMu.Unlock()
}

func (d *dnsResolver) isMediaDegraded(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	d.pinMu.Lock()
	until, ok := d.degradedMedia[ip]
	if ok && !time.Now().Before(until) {
		delete(d.degradedMedia, ip)
		ok = false
	}
	d.pinMu.Unlock()
	return ok
}

func (d *dnsResolver) filterDegradedMedia(resp []byte) ([]byte, bool) {
	offsets := ipv4RDATAOffsets(resp)
	if len(offsets) < 2 {
		return resp, false
	}
	ipAt := func(off int) netip.Addr {
		return netip.AddrFrom4([4]byte{resp[off], resp[off+1], resp[off+2], resp[off+3]})
	}
	first := ipAt(offsets[0])
	if !d.isMediaDegraded(first) && !isRUThrottledGFE(first.As4()) {
		return resp, false
	}
	preferred := -1
	for _, off := range offsets[1:] {
		ip := ipAt(off)
		if !d.isMediaDegraded(ip) && !isRUThrottledGFE(ip.As4()) {
			preferred = off
			break
		}
	}
	if preferred < 0 {
		for _, off := range offsets[1:] {
			if !d.isMediaDegraded(ipAt(off)) {
				preferred = off
				break
			}
		}
	}
	if preferred < 0 {
		return resp, false
	}
	swapFirstIPv4Answer(resp, preferred, offsets)
	return resp, true
}

func filterDNSAnswersIPv4(resp []byte, drop func(netip.Addr) bool) ([]byte, bool) {
	if len(resp) < 12 {
		return resp, false
	}
	qd := int(binary.BigEndian.Uint16(resp[4:6]))
	an := int(binary.BigEndian.Uint16(resp[6:8]))
	if an == 0 {
		return resp, false
	}
	off := 12
	for i := 0; i < qd; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+4 > len(resp) {
			return resp, false
		}
		off = next + 4
	}
	answersStart := off
	kept := make([][]byte, 0, an)
	removed := 0
	for i := 0; i < an; i++ {
		start := off
		next := skipDNSName(resp, off)
		if next < 0 || next+10 > len(resp) {
			return resp, false
		}
		rtype := binary.BigEndian.Uint16(resp[next : next+2])
		rclass := binary.BigEndian.Uint16(resp[next+2 : next+4])
		rdlen := int(binary.BigEndian.Uint16(resp[next+8 : next+10]))
		rdata := next + 10
		end := rdata + rdlen
		if end > len(resp) {
			return resp, false
		}
		dropRecord := false
		if rtype == 1 && rclass == 1 && rdlen == 4 {
			ip := netip.AddrFrom4([4]byte{resp[rdata], resp[rdata+1], resp[rdata+2], resp[rdata+3]})
			dropRecord = drop(ip)
		}
		if dropRecord {
			removed++
		} else {
			kept = append(kept, resp[start:end])
		}
		off = end
	}
	if removed == 0 {
		return resp, false
	}
	out := make([]byte, 0, len(resp)-4)
	out = append(out, resp[:answersStart]...)
	for _, rec := range kept {
		out = append(out, rec...)
	}
	out = append(out, resp[off:]...)
	binary.BigEndian.PutUint16(out[6:8], uint16(an-removed))
	return out, true
}

func appendIPv4Answers(resp []byte, ips []netip.Addr) ([]byte, bool) {
	if len(resp) < 12 || binary.BigEndian.Uint16(resp[4:6]) == 0 {
		return resp, false
	}
	qd := int(binary.BigEndian.Uint16(resp[4:6]))
	an := int(binary.BigEndian.Uint16(resp[6:8]))
	off := 12
	for i := 0; i < qd; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+4 > len(resp) {
			return resp, false
		}
		off = next + 4
	}
	var have [][4]byte
	for i := 0; i < an; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+10 > len(resp) {
			return resp, false
		}
		rtype := binary.BigEndian.Uint16(resp[next : next+2])
		rclass := binary.BigEndian.Uint16(resp[next+2 : next+4])
		rdlen := int(binary.BigEndian.Uint16(resp[next+8 : next+10]))
		rdata := next + 10
		end := rdata + rdlen
		if end > len(resp) {
			return resp, false
		}
		if rtype == 1 && rclass == 1 && rdlen == 4 {
			have = append(have, [4]byte{resp[rdata], resp[rdata+1], resp[rdata+2], resp[rdata+3]})
		}
		off = end
	}
	var records []byte
	added := 0
	for _, ip := range ips {
		if !isUsablePublicIPv4(ip) {
			continue
		}
		raw := ip.Unmap().As4()
		dup := false
		for _, h := range have {
			if h == raw {
				dup = true
				break
			}
		}
		if dup {
			continue
		}
		have = append(have, raw)
		records = append(records, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 1, 44, 0, 4)
		records = append(records, raw[:]...)
		added++
	}
	if added == 0 {
		return resp, false
	}
	out := make([]byte, 0, len(resp)+len(records))
	out = append(out, resp[:off]...)
	out = append(out, records...)
	out = append(out, resp[off:]...)
	binary.BigEndian.PutUint16(out[6:8], uint16(an+added))
	return out, true
}

func (e *Engine) markMediaFailure(host string, target targetAddr) {
	if e.dns == nil || !isYouTubeEcosystem(normalizeHostASCII(host)) {
		return
	}
	ip := target.effectiveIP()
	if e.isYouTubeProxyTarget(ip) {
		e.invalidateYouTubeProxy(ip)
		return
	}
	e.dns.markMediaDegraded(ip)
	e.noteDeadCDNFailure(host, ip)
}

func (e *Engine) clearMediaDegraded(ip netip.Addr) {
	if e.dns == nil {
		return
	}
	e.dns.clearMediaDegraded(ip)
}
