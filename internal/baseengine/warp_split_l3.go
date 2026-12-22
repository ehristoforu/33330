package baseengine

import (
	"encoding/binary"
	"net/netip"
)

var telegramDCv4Prefixes = []netip.Prefix{
	netip.MustParsePrefix("149.154.160.0/20"),
	netip.MustParsePrefix("91.108.4.0/22"),
	netip.MustParsePrefix("91.108.8.0/22"),
	netip.MustParsePrefix("91.108.12.0/22"),
	netip.MustParsePrefix("91.108.16.0/22"),
	netip.MustParsePrefix("91.108.20.0/22"),
	netip.MustParsePrefix("91.108.56.0/22"),
	netip.MustParsePrefix("91.105.192.0/23"),
	netip.MustParsePrefix("185.76.151.0/24"),
}

var telegramWebFrontend = netip.MustParseAddr("149.154.167.99")

var discordVoiceV4Prefixes = []netip.Prefix{
	netip.MustParsePrefix("66.22.192.0/18"),
	netip.MustParsePrefix("162.159.128.0/19"),
	netip.MustParsePrefix("138.128.136.0/21"),
}

var warpSplitExcludedV4 = netip.MustParsePrefix("100.64.0.0/10")

func isDisallowedWarpDst(ip netip.Addr) bool {
	if !ip.IsValid() {
		return true
	}
	ip = ip.Unmap()
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
		ip.IsMulticast() || ip.IsUnspecified() || ip.IsLinkLocalMulticast() {
		return true
	}
	return ip.Is4() && warpSplitExcludedV4.Contains(ip)
}

func isTelegramDCIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if ip.Is4() {
		if ip == telegramWebFrontend {
			return false
		}
		for _, p := range telegramDCv4Prefixes {
			if p.Contains(ip) {
				return true
			}
		}
		return false
	}
	b := ip.As16()
	seg0 := binary.BigEndian.Uint16(b[0:2])
	seg1 := binary.BigEndian.Uint16(b[2:4])
	seg2 := binary.BigEndian.Uint16(b[4:6])
	if seg0 == 0x2001 && seg1 == 0x0b28 && (seg2 == 0xf23c || seg2 == 0xf23d || seg2 == 0xf23f) {
		return true
	}
	if seg0 == 0x2001 && seg1 == 0x067c && seg2 == 0x04e8 {
		return true
	}
	return seg0 == 0x2a0a && (seg1&0xfff8) == 0xf280
}

func isSTUNVOIP(payload []byte) bool {
	if len(payload) < 20 || payload[0]&0xC0 != 0 {
		return false
	}
	if payload[4] != 0x21 || payload[5] != 0x12 || payload[6] != 0xA4 || payload[7] != 0x42 {
		return false
	}
	msgLen := int(binary.BigEndian.Uint16(payload[2:4]))
	return msgLen&0x03 == 0 && 20+msgLen <= len(payload)
}

func isDiscordVoiceDiscovery(payload []byte) bool {
	return len(payload) == 74 && payload[0] == 0 && payload[1] == 1 && payload[2] == 0 && payload[3] == 0x46
}

func isDiscordVoiceIP(ip netip.Addr) bool {
	if !ip.Is4() {
		return false
	}
	for _, p := range discordVoiceV4Prefixes {
		if p.Contains(ip) {
			return true
		}
	}
	return false
}

func isStaticWarpSplitUDP(ip netip.Addr, port int, payload []byte) bool {
	if !ip.IsValid() || port == 53 {
		return false
	}
	ip = ip.Unmap()
	if isDisallowedWarpDst(ip) {
		return false
	}
	if isTelegramDCIP(ip) {
		return true
	}
	if isSTUNVOIP(payload) {
		return true
	}
	if port == 3478 || port == 5349 || (port >= 19302 && port <= 19309) {
		return true
	}
	if port >= 1024 && isDiscordVoiceDiscovery(payload) {
		return true
	}
	return isDiscordVoiceIP(ip)
}
