package awgmode

import (
	"crypto/rand"
	"encoding/binary"
)

func nextSeed(state *uint64) uint64 {
	*state += 0x9E3779B97F4A7C15
	z := *state
	z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9
	z = (z ^ (z >> 27)) * 0x94D049BB133111EB
	return z ^ (z >> 31)
}

func seed64() uint64 {
	var raw [8]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return 0x5DEECE66D
	}
	return binary.LittleEndian.Uint64(raw[:])
}

func buildStealthDecoys(preset string, jc, jmin, jmax int, seed uint64) [][]byte {
	out := make([][]byte, 0, 8)
	if jc > 0 {
		if jc > 12 {
			jc = 12
		}
		minLen := jmin
		if minLen < 16 {
			minLen = 16
		}
		if minLen > 1024 {
			minLen = 1024
		}
		maxLen := jmax
		if maxLen < minLen {
			maxLen = minLen
		}
		if maxLen > 1024 {
			maxLen = 1024
		}
		span := uint64(maxLen - minLen + 1)
		state := seed
		for idx := 0; idx < jc; idx++ {
			h := nextSeed(&state) ^ 0xBF58476D1CE4E5B9
			h = nextSeed(&h)
			length := minLen + int(h%span)
			pkt := make([]byte, length)
			pkt[0] = 0x50 | byte(h&0x0F)
			for pos := 1; pos < length; pos++ {
				pkt[pos] = 0x40 | (byte(h>>(uint(pos%8)*8)) & 0x1F)
			}
			out = append(out, pkt)
		}
	}
	switch preset {
	case "off":
	case "full":
		out = append(out, buildQUICInitial(0xC0, 0x00000001, 1200, seed))
	case "dynamic":
		out = append(out, buildQUICInitial(0xD0, 0x6B3343CF, 160+int(seed%161), seed))
	case "dual-dns":
		out = append(out, buildDNSDecoy(seed), buildSTUNDecoy(seed))
	case "dual-quic":
		out = append(out, buildSTUNDecoy(seed), buildQUICInitial(0xC0, 0x00000001, 96, seed+19))
	default:
		out = append(out, buildQUICInitial(0xC0, 0x00000001, 96, seed))
	}
	return out
}

func buildQUICInitial(first byte, version uint32, total int, seed uint64) []byte {
	target := total
	if target < 64 {
		target = 64
	}
	if target > 1200 {
		target = 1200
	}
	pkt := make([]byte, 0, target)
	pkt = append(pkt, first,
		byte(version>>24), byte(version>>16), byte(version>>8), byte(version),
	)
	var cid0, cid1 [8]byte
	binary.LittleEndian.PutUint64(cid0[:], seed*0x9E3779B97F4A7C15)
	binary.LittleEndian.PutUint64(cid1[:], (seed+1)*0xBF58476D1CE4E5B9)
	pkt = append(pkt, 8)
	pkt = append(pkt, cid0[:]...)
	pkt = append(pkt, 8)
	pkt = append(pkt, cid1[:]...)
	pkt = append(pkt, 0x00)
	rem := uint16(target - 26)
	varint := uint16(0x4000) | (rem & 0x3FFF)
	pkt = append(pkt, byte(varint>>8), byte(varint))
	for len(pkt) < target {
		idx := byte(len(pkt))
		pkt = append(pkt, 0x41^(idx&0x03))
	}
	return pkt
}

func buildDNSDecoy(seed uint64) []byte {
	idHi := 0x50 + byte((seed>>8)&0x7F)
	idLo := byte(seed)
	pkt := []byte{
		idHi, idLo, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
		0x00, 0x00, 0x00, 0x00,
	}
	pkt = append(pkt, 0x0a)
	pkt = append(pkt, []byte("cloudflare")...)
	pkt = append(pkt, 0x03)
	pkt = append(pkt, []byte("com")...)
	pkt = append(pkt, 0x00, 0x00, 0x01, 0x00, 0x01)
	return pkt
}

func buildSTUNDecoy(seed uint64) []byte {
	pkt := []byte{0x00, 0x01, 0x00, 0x08, 0x21, 0x12, 0xA4, 0x42}
	var tx0 [8]byte
	var tx1 [4]byte
	binary.BigEndian.PutUint64(tx0[:], seed*0x9E3779B97F4A7C15)
	binary.BigEndian.PutUint32(tx1[:], uint32((seed+7)*0xBF58476D1CE4E5B9))
	pkt = append(pkt, tx0[:]...)
	pkt = append(pkt, tx1[:]...)
	pkt = append(pkt, 0x80, 0x22, 0x00, 0x04, 'F', 'C', 'R', 'A')
	return pkt
}
