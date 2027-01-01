package awgmode

import (
	"crypto/rand"
	"encoding/binary"
	"net/netip"
	"time"

	"golang.org/x/sys/unix"
)

func (b *udpBind) primeLocked(ap netip.AddrPort) {
	c := b.conn
	if c == nil || !ap.IsValid() || ap.Addr().IsUnspecified() {
		return
	}
	sc, err := c.SyscallConn()
	if err != nil {
		return
	}
	seed := randomSeed()
	count := 6 + int(seed%4)
	ttl := 3 + int((seed>>4)&1)
	is6 := ap.Addr().Is6()
	var setErr error
	setTTL := func(v int) {
		_ = sc.Control(func(fd uintptr) {
			if is6 {
				setErr = unix.SetsockoptInt(int(fd), unix.IPPROTO_IPV6, unix.IPV6_UNICAST_HOPS, v)
			} else {
				setErr = unix.SetsockoptInt(int(fd), unix.IPPROTO_IP, unix.IP_TTL, v)
			}
		})
	}
	setTTL(ttl)
	if setErr != nil {
		return
	}
	for i := 0; i < count; i++ {
		stepSeed := seed + uint64(i)*0x9E3779B97F4A7C15
		ragged := 64 + int((stepSeed>>8)%460)
		pkt := buildStunDecoy(stepSeed, ragged)
		_, _ = c.WriteToUDPAddrPort(pkt, ap)
	}
	setTTL(64)
}

func randomSeed() uint64 {
	var raw [8]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return uint64(time.Now().UnixNano())
	}
	return binary.LittleEndian.Uint64(raw[:])
}

func buildStunDecoy(seed uint64, totalLen int) []byte {
	if totalLen < 60 {
		totalLen = 60
	}
	if totalLen > 552 {
		totalLen = 552
	}
	attrLen := (totalLen - 20) &^ 3
	pkt := make([]byte, 0, 20+attrLen)
	pkt = append(pkt, 0x00, 0x01, byte(attrLen>>8), byte(attrLen), 0x21, 0x12, 0xA4, 0x42)
	for i := 0; i < 12; i++ {
		shift := uint((i % 8) * 8)
		pkt = append(pkt, byte(0x40|((seed>>shift)&0x03)))
	}
	if attrLen >= 4 {
		valLen := attrLen - 4
		pkt = append(pkt, 0x80, 0x22, byte(valLen>>8), byte(valLen))
		pattern := [4]byte{'w', 'e', 'b', '0'}
		for i := 0; i < valLen; i++ {
			pkt = append(pkt, pattern[i&3])
		}
	}
	return pkt
}
