package baseengine

import (
	"encoding/binary"
	"time"
)

func dnsServfail(query []byte) []byte {
	if len(query) < 12 {
		return nil
	}
	resp := append([]byte(nil), query...)
	resp[2] = (resp[2] | 0x80) &^ 0x02
	resp[3] = (resp[3] & 0xF0) | 0x82
	resp[6] = 0
	resp[7] = 0
	resp[8] = 0
	resp[9] = 0
	resp[10] = 0
	resp[11] = 0
	end := skipDNSName(query, 12)
	if end < 0 {
		return resp[:12]
	}
	end += 4
	if end > len(resp) {
		return resp[:12]
	}
	return resp[:end]
}

func skipDNSName(buf []byte, off int) int {
	for off < len(buf) {
		ln := buf[off]
		if ln == 0 {
			return off + 1
		}
		if ln&0xC0 == 0xC0 {
			if off+2 > len(buf) {
				return -1
			}
			return off + 2
		}
		off += 1 + int(ln)
	}
	return -1
}

func dnsMinTTL(resp []byte) time.Duration {
	if len(resp) < 12 {
		return 60 * time.Second
	}
	qd := int(binary.BigEndian.Uint16(resp[4:6]))
	an := int(binary.BigEndian.Uint16(resp[6:8]))
	off := 12
	for i := 0; i < qd; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+4 > len(resp) {
			return 60 * time.Second
		}
		off = next + 4
	}
	minTTL := uint32(0xffffffff)
	for i := 0; i < an; i++ {
		next := skipDNSName(resp, off)
		if next < 0 || next+10 > len(resp) {
			break
		}
		ttl := binary.BigEndian.Uint32(resp[next+4 : next+8])
		rdLen := int(binary.BigEndian.Uint16(resp[next+8 : next+10]))
		if ttl < minTTL {
			minTTL = ttl
		}
		off = next + 10 + rdLen
		if off > len(resp) {
			break
		}
	}
	if minTTL == 0xffffffff {
		return 60 * time.Second
	}
	d := time.Duration(minTTL) * time.Second
	if d < 30*time.Second {
		d = 30 * time.Second
	}
	if d > 300*time.Second {
		d = 300 * time.Second
	}
	return d
}
