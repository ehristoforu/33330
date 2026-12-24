package baseengine

import "encoding/binary"

func buildICMPPortUnreachable(orig []byte) []byte {
	if len(orig) < 20 {
		return nil
	}
	switch orig[0] >> 4 {
	case 4:
		return buildICMPv4PortUnreachable(orig)
	case 6:
		return buildICMPv6PortUnreachable(orig)
	}
	return nil
}

func buildICMPv4PortUnreachable(orig []byte) []byte {
	ihl := int(orig[0]&0x0f) * 4
	if ihl < 20 || len(orig) < ihl+8 || orig[9] != 17 {
		return nil
	}
	quoteLen := ihl + 8
	inner := make([]byte, 8+quoteLen)
	inner[0] = 3
	inner[1] = 3
	copy(inner[8:], orig[:quoteLen])
	binary.BigEndian.PutUint16(inner[2:4], icmpChecksum(inner))
	out := make([]byte, 20+len(inner))
	out[0] = 0x45
	binary.BigEndian.PutUint16(out[2:4], uint16(len(out)))
	out[8] = 64
	out[9] = 1
	copy(out[12:16], orig[16:20])
	copy(out[16:20], orig[12:16])
	putIPChecksum(out[:20])
	copy(out[20:], inner)
	return out
}

func buildICMPv6PortUnreachable(orig []byte) []byte {
	if len(orig) < 48 || (orig[6] != 6 && orig[6] != 17) {
		return nil
	}
	quoteLen := 40 + 8
	inner := make([]byte, 8+quoteLen)
	inner[0] = 1
	inner[1] = 4
	copy(inner[8:], orig[:quoteLen])
	out := make([]byte, 40+len(inner))
	out[0] = 0x60
	binary.BigEndian.PutUint16(out[4:6], uint16(len(inner)))
	out[6] = 58
	out[7] = 64
	src := [16]byte{}
	dst := [16]byte{}
	copy(dst[:], orig[24:40])
	copy(src[:], orig[8:24])
	copy(out[8:24], dst[:])
	copy(out[24:40], src[:])
	copy(out[40:], inner)
	icmp := out[40:]
	binary.BigEndian.PutUint16(icmp[2:4], icmpv6Checksum(dst[:], src[:], icmp))
	return out
}

func icmpChecksum(data []byte) uint16 {
	var sum uint32
	for i := 0; i+1 < len(data); i += 2 {
		sum += uint32(binary.BigEndian.Uint16(data[i : i+2]))
	}
	if len(data)%2 == 1 {
		sum += uint32(data[len(data)-1]) << 8
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	return ^uint16(sum)
}

func icmpv6Checksum(src, dst, icmp []byte) uint16 {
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
	add([]byte{0, 0, byte(len(icmp) >> 8), byte(len(icmp)), 0, 0, 0, 58})
	add(icmp)
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	return ^uint16(sum)
}
