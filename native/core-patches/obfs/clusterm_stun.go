package obfs

import (
	"crypto/rand"
	"encoding/binary"
	"hash/crc32"
	"net/netip"
)

func writeSTUNHeader(b []byte, messageType, length uint16) {
	binary.BigEndian.PutUint16(b, messageType)
	binary.BigEndian.PutUint16(b[2:], length)
	copy(b[4:], stunCookie[:])
	_, _ = rand.Read(b[8:20])
}

// stunFingerprint appends FINGERPRINT over b, as the C code does before it writes the message length.
func stunFingerprint(b []byte) []byte {
	out := append(b, 0x80, 0x28, 0, 4, 0, 0, 0, 0)
	binary.BigEndian.PutUint32(out[len(out)-4:], crc32.ChecksumIEEE(b)^0x5354554E)
	return out
}

func stunBindingRequestPacket() []byte {
	b := make([]byte, stunHeader, stunHeader+8)
	writeSTUNHeader(b, stunBindingRequest, 0)
	b = stunFingerprint(b)
	binary.BigEndian.PutUint16(b[2:], 8)
	return b
}

func stunBindingSuccessPacket(txid []byte, from netip.AddrPort) []byte {
	if !from.Addr().Unmap().Is4() {
		return nil
	}
	b := make([]byte, stunHeader, stunHeader+20)
	writeSTUNHeader(b, stunBindingSuccess, 0)
	copy(b[8:20], txid)
	port, addr := from.Port(), from.Addr().Unmap().As4()
	b = append(b, 0, 0x20, 0, 8, 0, 1,
		byte(port>>8)^stunCookie[0], byte(port)^stunCookie[1],
		addr[0]^stunCookie[0], addr[1]^stunCookie[1], addr[2]^stunCookie[2], addr[3]^stunCookie[3])
	b = stunFingerprint(b)
	binary.BigEndian.PutUint16(b[2:], 20)
	return b
}

func unwrapSTUN(raw []byte, from netip.AddrPort) (payload, reply []byte) {
	if len(raw) < 8 || [4]byte(raw[4:8]) != stunCookie {
		return nil, nil
	}
	switch binary.BigEndian.Uint16(raw) {
	case stunBindingRequest:
		if len(raw) >= stunHeader {
			return nil, stunBindingSuccessPacket(raw[8:20], from)
		}
	case stunDataIndication:
		if len(raw) < stunDataHeader || int(binary.BigEndian.Uint16(raw[2:]))+stunHeader > len(raw) ||
			binary.BigEndian.Uint16(raw[20:]) != stunAttrData {
			return nil, nil
		}
		size := int(binary.BigEndian.Uint16(raw[22:]))
		if size+stunDataHeader > len(raw) {
			return nil, nil
		}
		return raw[stunDataHeader : stunDataHeader+size], nil
	}
	return nil, nil
}
