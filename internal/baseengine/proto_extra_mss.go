package baseengine

import "encoding/binary"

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
