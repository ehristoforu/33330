package baseengine

import (
	"encoding/binary"
	"net/netip"

	"gvisor.dev/gvisor/pkg/tcpip"
)

func isUDPIPv4OrV6(pkt []byte) bool {
	if len(pkt) < 20 {
		return false
	}
	switch pkt[0] >> 4 {
	case 4:
		ihl := int(pkt[0]&0x0f) * 4
		if ihl < 20 || len(pkt) < ihl+8 || pkt[9] != 17 {
			return false
		}
		frag := binary.BigEndian.Uint16(pkt[6:8])
		if frag&0x1fff != 0 {
			return false
		}
		return true
	case 6:
		return len(pkt) >= 48 && pkt[6] == 17
	}
	return false
}

func parseUDPPacket(pkt []byte) (src netip.Addr, srcPort uint16, dst netip.Addr, dstPort uint16, payload []byte, ok bool) {
	if len(pkt) < 20 {
		return
	}
	switch pkt[0] >> 4 {
	case 4:
		ihl := int(pkt[0]&0x0f) * 4
		if ihl < 20 || len(pkt) < ihl+8 || pkt[9] != 17 {
			return
		}
		src, _ = netip.AddrFromSlice(pkt[12:16])
		dst, _ = netip.AddrFromSlice(pkt[16:20])
		off := ihl
		ulen := int(binary.BigEndian.Uint16(pkt[off+4 : off+6]))
		if ulen < 8 || off+ulen > len(pkt) {
			return
		}
		srcPort = binary.BigEndian.Uint16(pkt[off : off+2])
		dstPort = binary.BigEndian.Uint16(pkt[off+2 : off+4])
		payload = pkt[off+8 : off+ulen]
	case 6:
		if len(pkt) < 48 || pkt[6] != 17 {
			return
		}
		src, _ = netip.AddrFromSlice(pkt[8:24])
		dst, _ = netip.AddrFromSlice(pkt[24:40])
		off := 40
		ulen := int(binary.BigEndian.Uint16(pkt[off+4 : off+6]))
		if ulen < 8 || off+ulen > len(pkt) {
			return
		}
		srcPort = binary.BigEndian.Uint16(pkt[off : off+2])
		dstPort = binary.BigEndian.Uint16(pkt[off+2 : off+4])
		payload = pkt[off+8 : off+ulen]
	default:
		return
	}
	src = src.Unmap()
	dst = dst.Unmap()
	ok = true
	return
}

func (t *tunRuntime) handleUDP(pkt []byte) {
	if !t.e.cfg.UDP {
		if reply := buildICMPPortUnreachable(pkt); reply != nil {
			t.writePacket(reply)
		}
		return
	}
	src, srcPort, dst, dstPort, payload, ok := parseUDPPacket(pkt)
	if !ok {
		return
	}
	if dstPort == 53 {
		t.e.dns.handleQuery(src, srcPort, dst, dstPort, payload, t.writePacket)
		return
	}
	if t.e.udp.handlePacket(src, srcPort, dst, dstPort, payload, t.writePacket) {
		if reply := buildICMPPortUnreachable(pkt); reply != nil {
			t.writePacket(reply)
		}
	}
}

func tcpipToNetip(a tcpip.Address) netip.Addr {
	switch a.Len() {
	case 4:
		return netip.AddrFrom4(a.As4())
	case 16:
		return netip.AddrFrom16(a.As16()).Unmap()
	}
	return netip.Addr{}
}

func buildUDPPacket(src netip.Addr, srcPort uint16, dst netip.Addr, dstPort uint16, payload []byte) []byte {
	if !src.IsValid() || !dst.IsValid() {
		return nil
	}
	if src.Is4() && dst.Is4() {
		ulen := 8 + len(payload)
		total := 20 + ulen
		pkt := make([]byte, total)
		pkt[0] = 0x45
		binary.BigEndian.PutUint16(pkt[2:4], uint16(total))
		pkt[8] = 64
		pkt[9] = 17
		copy(pkt[12:16], src.AsSlice())
		copy(pkt[16:20], dst.AsSlice())
		putIPChecksum(pkt[:20])
		off := 20
		binary.BigEndian.PutUint16(pkt[off:off+2], srcPort)
		binary.BigEndian.PutUint16(pkt[off+2:off+4], dstPort)
		binary.BigEndian.PutUint16(pkt[off+4:off+6], uint16(ulen))
		copy(pkt[off+8:], payload)
		return pkt
	}
	if src.Is6() && dst.Is6() {
		ulen := 8 + len(payload)
		total := 40 + ulen
		pkt := make([]byte, total)
		pkt[0] = 0x60
		binary.BigEndian.PutUint16(pkt[4:6], uint16(ulen))
		pkt[6] = 17
		pkt[7] = 64
		copy(pkt[8:24], src.AsSlice())
		copy(pkt[24:40], dst.AsSlice())
		off := 40
		binary.BigEndian.PutUint16(pkt[off:off+2], srcPort)
		binary.BigEndian.PutUint16(pkt[off+2:off+4], dstPort)
		binary.BigEndian.PutUint16(pkt[off+4:off+6], uint16(ulen))
		copy(pkt[off+8:], payload)
		putUDPChecksumV6(pkt, src, dst, off, ulen)
		return pkt
	}
	return nil
}

func putIPChecksum(hdr []byte) {
	hdr[10] = 0
	hdr[11] = 0
	var sum uint32
	for i := 0; i+1 < len(hdr); i += 2 {
		sum += uint32(binary.BigEndian.Uint16(hdr[i : i+2]))
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	binary.BigEndian.PutUint16(hdr[10:12], ^uint16(sum))
}

func putUDPChecksumV6(pkt []byte, src, dst netip.Addr, udpOff, ulen int) {
	var sum uint32
	srcBytes := src.AsSlice()
	dstBytes := dst.AsSlice()
	for i := 0; i+1 < 16; i += 2 {
		sum += uint32(binary.BigEndian.Uint16(srcBytes[i : i+2]))
		sum += uint32(binary.BigEndian.Uint16(dstBytes[i : i+2]))
	}
	sum += uint32(ulen)
	sum += uint32(17)
	udp := pkt[udpOff : udpOff+ulen]
	udp[6] = 0
	udp[7] = 0
	for i := 0; i+1 < ulen; i += 2 {
		sum += uint32(binary.BigEndian.Uint16(udp[i : i+2]))
	}
	if ulen%2 == 1 {
		sum += uint32(udp[ulen-1]) << 8
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	cs := ^uint16(sum)
	if cs == 0 {
		cs = 0xffff
	}
	binary.BigEndian.PutUint16(udp[6:8], cs)
}
