package main

import (
	"bufio"
	"encoding/binary"
	"fmt"
	"io"
	"net"
)

func readSOCKSAddr(br *bufio.Reader, atyp byte) (string, int, error) {
	switch atyp {
	case 0x01: // IPv4
		b := make([]byte, 4)
		if _, err := io.ReadFull(br, b); err != nil {
			return "", 0, err
		}
		port, err := readPort(br)
		return net.IP(b).String(), port, err
	case 0x03: // domain
		l := make([]byte, 1)
		if _, err := io.ReadFull(br, l); err != nil {
			return "", 0, err
		}
		b := make([]byte, int(l[0]))
		if _, err := io.ReadFull(br, b); err != nil {
			return "", 0, err
		}
		port, err := readPort(br)
		return string(b), port, err
	case 0x04: // IPv6
		b := make([]byte, 16)
		if _, err := io.ReadFull(br, b); err != nil {
			return "", 0, err
		}
		port, err := readPort(br)
		return net.IP(b).String(), port, err
	default:
		return "", 0, fmt.Errorf("bad atyp %d", atyp)
	}
}

func readPort(br *bufio.Reader) (int, error) {
	b := make([]byte, 2)
	if _, err := io.ReadFull(br, b); err != nil {
		return 0, err
	}
	return int(binary.BigEndian.Uint16(b)), nil
}

func socksReply(rep byte, ip net.IP, port int) []byte {
	out := []byte{5, rep, 0x00}
	if ip4 := ip.To4(); ip4 != nil {
		out = append(out, 0x01)
		out = append(out, ip4...)
	} else if ip != nil {
		out = append(out, 0x04)
		out = append(out, ip.To16()...)
	} else {
		out = append(out, 0x01, 0, 0, 0, 0)
	}
	out = binary.BigEndian.AppendUint16(out, uint16(port))
	return out
}

func parseSOCKSUDPHeader(b []byte) (string, int, int, error) {
	if len(b) < 4 || b[0] != 0 || b[1] != 0 || b[2] != 0 {
		return "", 0, 0, fmt.Errorf("short")
	}
	off := 4
	switch b[3] {
	case 0x01:
		if len(b) < off+4+2 {
			return "", 0, 0, fmt.Errorf("short v4")
		}
		ip := net.IP(b[off : off+4])
		port := int(binary.BigEndian.Uint16(b[off+4 : off+6]))
		return ip.String(), port, off + 6, nil
	case 0x03:
		if len(b) < off+1 {
			return "", 0, 0, fmt.Errorf("short dom")
		}
		l := int(b[off])
		off++
		if len(b) < off+l+2 {
			return "", 0, 0, fmt.Errorf("short dom body")
		}
		host := string(b[off : off+l])
		off += l
		port := int(binary.BigEndian.Uint16(b[off : off+2]))
		return host, port, off + 2, nil
	case 0x04:
		if len(b) < off+16+2 {
			return "", 0, 0, fmt.Errorf("short v6")
		}
		ip := net.IP(b[off : off+16])
		port := int(binary.BigEndian.Uint16(b[off+16 : off+18]))
		return ip.String(), port, off + 18, nil
	default:
		return "", 0, 0, fmt.Errorf("bad atyp")
	}
}

func buildSOCKSUDPHeader(ip net.IP, port int, payload []byte) []byte {
	out := []byte{0, 0, 0}
	if ip4 := ip.To4(); ip4 != nil {
		out = append(out, 0x01)
		out = append(out, ip4...)
	} else {
		out = append(out, 0x04)
		out = append(out, ip.To16()...)
	}
	out = binary.BigEndian.AppendUint16(out, uint16(port))
	return append(out, payload...)
}
