package baseengine

import (
	"encoding/binary"
	"net/netip"
	"strings"
)

type dnsQuestion struct {
	txid  uint16
	flags uint16
	name  string
	qtype uint16
	qend  int
}

func parseDNSQuestion(pkt []byte) (dnsQuestion, bool) {
	if len(pkt) < 12 || pkt[2]&0x80 != 0 {
		return dnsQuestion{}, false
	}
	if binary.BigEndian.Uint16(pkt[4:6]) == 0 {
		return dnsQuestion{}, false
	}
	name, next, ok := decodeDNSName(pkt, 12)
	if !ok || next+4 > len(pkt) {
		return dnsQuestion{}, false
	}
	return dnsQuestion{
		txid:  binary.BigEndian.Uint16(pkt[0:2]),
		flags: binary.BigEndian.Uint16(pkt[2:4]),
		name:  strings.ToLower(strings.TrimSuffix(name, ".")),
		qtype: binary.BigEndian.Uint16(pkt[next : next+2]),
		qend:  next + 4,
	}, true
}

func decodeDNSName(pkt []byte, off int) (string, int, bool) {
	var labels []string
	next := -1
	hops := 0
	for {
		if off >= len(pkt) || hops > 24 {
			return "", 0, false
		}
		ln := int(pkt[off])
		if ln == 0 {
			if next < 0 {
				next = off + 1
			}
			break
		}
		if ln&0xC0 == 0xC0 {
			if off+1 >= len(pkt) {
				return "", 0, false
			}
			if next < 0 {
				next = off + 2
			}
			off = int(pkt[off]&0x3F)<<8 | int(pkt[off+1])
			hops++
			continue
		}
		if ln > 63 || off+1+ln > len(pkt) {
			return "", 0, false
		}
		labels = append(labels, string(pkt[off+1:off+1+ln]))
		off += 1 + ln
	}
	return strings.Join(labels, "."), next, true
}

func synthesizeDNSReply(query []byte, q dnsQuestion, rcode uint16, ipv4 []byte) []byte {
	if q.qend < 12 || q.qend > len(query) {
		return nil
	}
	an := uint16(0)
	if len(ipv4) == 4 {
		an = 1
	}
	out := make([]byte, 0, q.qend+16)
	out = append(out, byte(q.txid>>8), byte(q.txid))
	flags := uint16(0x8080) | (q.flags & 0x0100) | (rcode & 0x000F)
	out = append(out, byte(flags>>8), byte(flags))
	out = append(out, 0, 1)
	out = append(out, byte(an>>8), byte(an))
	out = append(out, 0, 0, 0, 0)
	out = append(out, query[12:q.qend]...)
	if an == 1 {
		out = append(out, 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4)
		out = append(out, ipv4...)
	}
	return out
}

func ipv4RDATAOffsets(resp []byte) []int {
	if len(resp) < 12 {
		return nil
	}
	qd := int(binary.BigEndian.Uint16(resp[4:6]))
	an := int(binary.BigEndian.Uint16(resp[6:8]))
	if an == 0 {
		return nil
	}
	off := 12
	for i := 0; i < qd; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+4 > len(resp) {
			return nil
		}
		off = next + 4
	}
	var out []int
	for i := 0; i < an && i < 64; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+10 > len(resp) {
			break
		}
		rtype := binary.BigEndian.Uint16(resp[next : next+2])
		rclass := binary.BigEndian.Uint16(resp[next+2 : next+4])
		rdlen := int(binary.BigEndian.Uint16(resp[next+8 : next+10]))
		rdata := next + 10
		if rdata+rdlen > len(resp) {
			break
		}
		if rtype == 1 && rclass == 1 && rdlen == 4 {
			out = append(out, rdata)
		}
		off = rdata + rdlen
	}
	return out
}

func extractIPv4Answers(resp []byte) [][4]byte {
	offsets := ipv4RDATAOffsets(resp)
	out := make([][4]byte, 0, len(offsets))
	for _, off := range offsets {
		out = append(out, [4]byte{resp[off], resp[off+1], resp[off+2], resp[off+3]})
	}
	return out
}

func swapFirstIPv4Answer(resp []byte, off int, offs []int) {
	if len(offs) == 0 || off < 0 || off+4 > len(resp) {
		return
	}
	first := offs[0]
	if first == off {
		return
	}
	var tmp [4]byte
	copy(tmp[:], resp[first:first+4])
	copy(resp[first:first+4], resp[off:off+4])
	copy(resp[off:off+4], tmp[:])
}

func isRUThrottledGFE(ip [4]byte) bool {
	if ip[0] == 142 && ip[1] == 251 && ip[2] >= 148 && ip[2] <= 159 {
		return true
	}
	return ip[0] == 172 && ip[1] == 217 && ip[2] >= 112 && ip[2] <= 119
}

func reorderCleanIPv4(resp []byte) bool {
	offsets := ipv4RDATAOffsets(resp)
	if len(offsets) < 2 {
		return false
	}
	for _, off := range offsets {
		ip := [4]byte{resp[off], resp[off+1], resp[off+2], resp[off+3]}
		if !isRUThrottledGFE(ip) {
			if off == offsets[0] {
				return false
			}
			swapFirstIPv4Answer(resp, off, offsets)
			return true
		}
	}
	return false
}

func allIPv4Throttled(resp []byte) bool {
	answers := extractIPv4Answers(resp)
	if len(answers) == 0 {
		return false
	}
	for _, ip := range answers {
		if !isRUThrottledGFE(ip) {
			return false
		}
	}
	return true
}

func hasCleanIPv4(resp []byte) bool {
	answers := extractIPv4Answers(resp)
	for _, ip := range answers {
		if !isRUThrottledGFE(ip) {
			return true
		}
	}
	return false
}

func matchesAnySuffix(host string, suffixes []string) bool {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if h == "" {
		return false
	}
	for _, sfx := range suffixes {
		s := strings.Trim(strings.ToLower(strings.TrimSpace(sfx)), ".")
		if s == "" {
			continue
		}
		if h == s || strings.HasSuffix(h, "."+s) {
			return true
		}
	}
	return false
}

var youtubeEcosystemSuffixes = []string{
	"youtube.com",
	"googlevideo.com",
	"ytimg.com",
	"youtubei.googleapis.com",
	"ggpht.com",
	"youtu.be",
}

func isYouTubeEcosystem(host string) bool {
	return matchesAnySuffix(host, youtubeEcosystemSuffixes)
}

func isSpecificGooglevideoNode(host string) bool {
	h := strings.ToLower(strings.TrimSuffix(host, "."))
	return strings.HasSuffix(h, ".googlevideo.com") && strings.Contains(h, "---sn-")
}

func isGooglevideoHost(host string) bool {
	h := strings.ToLower(strings.TrimSuffix(host, "."))
	return h == "googlevideo.com" || strings.HasSuffix(h, ".googlevideo.com")
}

func shouldResolveCleanVideo(host string, current, proxy netip.Addr) bool {
	return isGooglevideoHost(host) && current.IsValid() && !proxy.IsValid()
}

func buildDNSQueryWire(host string) []byte {
	name := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if name == "" || len(name) > 253 {
		return nil
	}
	pkt := make([]byte, 12, 12+len(name)+6)
	id := uint16(0x4000 + randomInt(0x3fff))
	pkt[0] = byte(id >> 8)
	pkt[1] = byte(id)
	pkt[2] = 0x01
	pkt[4] = 0x00
	pkt[5] = 0x01
	for _, label := range strings.Split(name, ".") {
		if label == "" || len(label) > 63 {
			return nil
		}
		pkt = append(pkt, byte(len(label)))
		pkt = append(pkt, label...)
	}
	pkt = append(pkt, 0x00, 0x00, 0x01, 0x00, 0x01)
	return pkt
}

func isRussianDomesticDomain(host string) bool {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if strings.HasSuffix(h, ".ru") || strings.HasSuffix(h, ".su") || strings.HasSuffix(h, ".xn--p1ai") || h == "ru" {
		return true
	}
	return matchesAnySuffix(h, []string{
		"vk.com", "vk.me", "userapi.com", "vk-cdn.net", "vkuseraudio.net", "vkuservideo.net",
		"yandex.net", "yastatic.net", "ya.ru", "gosuslugi.ru", "sberbank.ru", "tbank.ru",
		"ozon.ru", "wildberries.ru", "avito.ru", "rutube.ru",
	})
}
