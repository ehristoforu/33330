package proxy

import (
	"encoding/binary"
	"net"
	"net/netip"
	"strconv"
)

// parseUDPRequest reads a client's datagram (RFC 1928 7): its destination as
// host:port, and the packet. A fragment is dropped: fragments are optional,
// and no client sends them.
func parseUDPRequest(b []byte) (target string, payload []byte, ok bool) {
	if len(b) < 4 || b[0] != 0 || b[1] != 0 || b[2] != 0 {
		return "", nil, false
	}
	var host string
	at := 4
	switch b[3] {
	case socksAtypIPv4, socksAtypIPv6:
		size := net.IPv4len
		if b[3] == socksAtypIPv6 {
			size = net.IPv6len
		}
		if len(b) < at+size {
			return "", nil, false
		}
		ip, _ := netip.AddrFromSlice(b[at : at+size])
		host = ip.String()
		at += size
	case socksAtypDomain:
		if len(b) < at+1 || b[at] == 0 || len(b) < at+1+int(b[at]) {
			return "", nil, false
		}
		host = string(b[at+1 : at+1+int(b[at])])
		at += 1 + int(b[at])
	default:
		return "", nil, false
	}
	if len(b) < at+2 {
		return "", nil, false
	}
	port := binary.BigEndian.Uint16(b[at:])
	return net.JoinHostPort(host, strconv.Itoa(int(port))), b[at+2:], true
}

// udpReplyHeader is the header of the replies from target, which names it as
// the client did (Guardian proxy does not say which address a name resolved
// to).
func udpReplyHeader(target string) []byte {
	host, portText, err := net.SplitHostPort(target)
	if err != nil {
		return []byte{0, 0, 0, socksAtypIPv4, 0, 0, 0, 0, 0, 0}
	}
	port, _ := strconv.ParseUint(portText, 10, 16)
	header := []byte{0, 0, 0}
	if ip, err := netip.ParseAddr(host); err == nil {
		if ip.Is4() {
			header = append(header, socksAtypIPv4)
		} else {
			header = append(header, socksAtypIPv6)
		}
		header = append(header, ip.AsSlice()...)
	} else {
		header = append(header, socksAtypDomain, byte(len(host)))
		header = append(header, host...)
	}
	return binary.BigEndian.AppendUint16(header, uint16(port))
}
