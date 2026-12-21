package baseengine

import (
	"encoding/binary"
	"net/netip"
	"strings"
	"time"
)

var defaultWarpSplitSuffixes = []string{
	"discord.com",
	"discordapp.com",
	"discordapp.net",
	"discord.gg",
	"discord.media",
	"discordcdn.com",
	"whatsapp.net",
	"whatsapp.com",
	"signal.org",
	"viber.com",
	"supercell.com",
	"brawlstarsgame.com",
	"clashroyaleapp.com",
	"clashofclans.com",
	"roblox.com",
	"rbxcdn.com",
	"epicgames.com",
	"riotgames.com",
	"instagram.com",
	"cdninstagram.com",
	"fbcdn.net",
	"facebook.com",
	"x.com",
	"twitter.com",
	"twimg.com",
	"patreon.com",
	"medium.com",
	"rutracker.org",
}

var ruDomesticSuffixes = []string{
	"vk.com",
	"vk.me",
	"userapi.com",
	"vk-cdn.net",
	"vkuseraudio.net",
	"vkuservideo.net",
	"yandex.net",
	"yastatic.net",
	"ya.ru",
	"gosuslugi.ru",
	"sberbank.ru",
	"tbank.ru",
	"ozon.ru",
	"wildberries.ru",
	"avito.ru",
	"rutube.ru",
}

type dnsAnswerAddr struct {
	addr netip.Addr
	ttl  uint32
}

func (r *warpRouter) noteDNSResponse(query, resp []byte) {
	name := dnsQuestionName(query)
	if name == "" {
		name = dnsQuestionName(resp)
	}
	if name == "" {
		return
	}
	decision := r.routeHost(name)
	if decision == routeNone {
		return
	}
	answers := dnsAnswerAddrs(resp)
	if len(answers) == 0 {
		return
	}
	now := time.Now()
	r.mu.Lock()
	defer r.mu.Unlock()
	target := r.warpIPs
	if decision == routeBypass {
		target = r.bypassIPs
	}
	if len(target) > 8192 {
		target = make(map[netip.Addr]time.Time)
		if decision == routeBypass {
			r.bypassIPs = target
		} else {
			r.warpIPs = target
		}
	}
	for _, ans := range answers {
		ttl := time.Duration(ans.ttl) * time.Second
		if ttl < 30*time.Second {
			ttl = 30 * time.Second
		}
		if ttl > time.Hour {
			ttl = time.Hour
		}
		target[ans.addr.Unmap()] = now.Add(ttl)
	}
}

func dnsQuestionName(msg []byte) string {
	if len(msg) < 13 {
		return ""
	}
	off := 12
	var parts []string
	for off < len(msg) {
		ln := int(msg[off])
		if ln == 0 {
			break
		}
		if ln&0xC0 != 0 {
			return ""
		}
		off++
		if off+ln > len(msg) {
			return ""
		}
		parts = append(parts, string(msg[off:off+ln]))
		off += ln
	}
	return normalizeHost(strings.Join(parts, "."))
}

func dnsAnswerAddrs(resp []byte) []dnsAnswerAddr {
	if len(resp) < 12 {
		return nil
	}
	qd := int(binary.BigEndian.Uint16(resp[4:6]))
	an := int(binary.BigEndian.Uint16(resp[6:8]))
	off := 12
	for i := 0; i < qd; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+4 > len(resp) {
			return nil
		}
		off = next + 4
	}
	out := make([]dnsAnswerAddr, 0, an)
	for i := 0; i < an; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+10 > len(resp) {
			break
		}
		typ := binary.BigEndian.Uint16(resp[next : next+2])
		ttl := binary.BigEndian.Uint32(resp[next+4 : next+8])
		rdLen := int(binary.BigEndian.Uint16(resp[next+8 : next+10]))
		off = next + 10 + rdLen
		if off > len(resp) {
			break
		}
		if typ != 1 && typ != 28 {
			continue
		}
		rdata := resp[next+10 : off]
		addr, ok := netip.AddrFromSlice(rdata)
		if !ok {
			continue
		}
		out = append(out, dnsAnswerAddr{addr: addr.Unmap(), ttl: ttl})
	}
	return out
}
