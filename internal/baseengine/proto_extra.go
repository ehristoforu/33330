package baseengine

import (
	"encoding/binary"
	"net/netip"
	"strings"
	"time"
)

const (
	ServerReplyUnknown = iota
	ServerReplyRecord
	ServerReplyAlert
	ServerReplyHelloRetry
	ServerReplyOther
)

func classifyServerReply(buf []byte) int {
	if len(buf) < 2 {
		return ServerReplyUnknown
	}
	if buf[0] == 0x15 {
		return ServerReplyAlert
	}
	if buf[0] != 0x16 {
		return ServerReplyOther
	}
	if len(buf) > 5 && buf[5] == 0x02 {
		return ServerReplyHelloRetry
	}
	if len(buf) > 5 && buf[5] == 0x01 {
		return ServerReplyRecord
	}
	return ServerReplyRecord
}

func isFatalTLS13Alert(buf []byte) bool {
	if len(buf) < 7 || buf[0] != 0x15 {
		return false
	}
	if tlsU16(buf, 3) < 2 {
		return false
	}
	return buf[5] == 2
}

func hasPQTLSHello(buf []byte) bool {
	if !isTLSClientHello(buf) {
		return false
	}
	skip := findExtBlock(buf)
	off := findTLSExtOffset(0x002b, buf, skip)
	if off == 0 || off+6 > len(buf) {
		return false
	}
	extLen := int(tlsU16(buf, off+2))
	if extLen < 3 {
		return false
	}
	listLen := int(buf[off+4])
	if listLen+1 > extLen || off+5+listLen > len(buf) {
		listLen = extLen - 1
	}
	for p := off + 5; p+1 < off+5+listLen; p += 2 {
		v := tlsU16(buf, p)
		if v == 0x11ec || v == 0x11ed || v == 0x6399 {
			return true
		}
	}
	return false
}

func normalizeHostASCII(host string) string {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	return h
}

var aiSmartDNSSuffixes = []string{
	"gemini.google.com",
	"generativelanguage.googleapis.com",
	"aistudio.google.com",
	"notebooklm.google.com",
	"labs.google",
	"chatgpt.com",
	"openai.com",
	"oaistatic.com",
	"oaiusercontent.com",
	"claude.ai",
	"anthropic.com",
	"claudeusercontent.com",
	"grok.com",
	"x.ai",
	"perplexity.ai",
	"copilot.microsoft.com",
	"sydney.bing.com",
}

var gameSmartDNSSuffixes = []string{
	"supercell.com",
	"supercell.net",
	"supercellid.com",
	"supercellstore.com",
	"brawlstars.com",
	"brawlstarsgame.com",
	"clashroyale.com",
	"clashroyaleapp.com",
	"clashofclans.com",
	"clashmini.com",
	"squadbustersgame.com",
	"haydaygame.com",
	"boombeach.com",
}

func isAISmartDNSDomain(host string) bool {
	return matchesAnySuffix(normalizeHostASCII(host), aiSmartDNSSuffixes)
}

func isGameSmartDNSDomain(host string) bool {
	return matchesAnySuffix(normalizeHostASCII(host), gameSmartDNSSuffixes)
}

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

const ipv4ProtoTCP = 6
const ipv6NextHeaderTCP = 6

func clampMSSInTCPPacket(pkt []byte, max uint16) bool {
	if len(pkt) < 40 || max == 0 {
		return false
	}
	version := pkt[0] >> 4
	var tcpStart int
	switch version {
	case 4:
		ihl := int(pkt[0]&0x0f) * 4
		if ihl < 20 || len(pkt) < ihl+20 || pkt[9] != ipv4ProtoTCP {
			return false
		}
		tcpStart = ihl
	case 6:
		if pkt[6] != ipv6NextHeaderTCP {
			return false
		}
		tcpStart = 40
	default:
		return false
	}
	tcp := pkt[tcpStart:]
	if len(tcp) < 20 {
		return false
	}
	off := int(tcp[12]>>4) * 4
	if off < 20 || off > len(tcp) {
		return false
	}
	if tcp[13]&0x02 == 0 {
		return false
	}
	changed := false
	for i := 20; i < off; {
		kind := tcp[i]
		if kind == 0 {
			break
		}
		if kind == 1 {
			i++
			continue
		}
		if i+1 >= off {
			break
		}
		ln := int(tcp[i+1])
		if ln < 2 || i+ln > off {
			break
		}
		if kind == 2 && ln == 4 {
			cur := binary.BigEndian.Uint16(tcp[i+2 : i+4])
			if cur > max {
				binary.BigEndian.PutUint16(tcp[i+2:i+4], max)
				changed = true
			}
		}
		i += ln
	}
	if !changed {
		return false
	}
	tcp[16], tcp[17] = 0, 0
	var src, dst []byte
	if version == 4 {
		src = pkt[12:16]
		dst = pkt[16:20]
	} else {
		src = pkt[8:24]
		dst = pkt[24:40]
	}
	sum := tcpChecksum(src, dst, tcp)
	tcp[16], tcp[17] = byte(sum>>8), byte(sum)
	return true
}

func tcpChecksum(src, dst, tcp []byte) uint16 {
	var sum uint32
	add := func(b []byte) {
		for i := 0; i+1 < len(b); i += 2 {
			sum += uint32(binary.BigEndian.Uint16(b[i : i+2]))
		}
		if len(b)%2 == 1 {
			sum += uint32(b[len(b)-1]) << 8
		}
	}
	add(src)
	add(dst)
	add([]byte{0, ipv4ProtoTCP})
	add([]byte{byte(len(tcp) >> 8), byte(len(tcp))})
	add(tcp)
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	return ^uint16(sum)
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
