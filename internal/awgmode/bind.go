package awgmode

import (
	"encoding/binary"
	"strings"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
)

const (
	initiationPacketSize = 148
	transportPacketMin   = 32
)

type reservedBind struct {
	inner    *udpBind
	reserved [3]byte
	enabled  bool
	stealth  bool
	preset   string
	jc       int
	jmin     int
	jmax     int
	s1       int
	s4       int
	h1       uint32
	h2       uint32
	h4       uint32
	custom   []string
}

func newReservedBind(cfg Config) *reservedBind {
	return &reservedBind{
		inner:    newUDPBind(),
		reserved: cfg.ReservedBytes(),
		enabled:  cfg.HasReserved(),
		stealth:  cfg.AwgStealth,
		preset:   strings.ToLower(strings.TrimSpace(cfg.I1Preset)),
		jc:       cfg.Awg.Jc,
		jmin:     cfg.Awg.Jmin,
		jmax:     cfg.Awg.Jmax,
		s1:       cfg.Awg.S1,
		s4:       cfg.Awg.S4,
		h1:       cfg.Awg.H1,
		h2:       cfg.Awg.H2,
		h4:       cfg.Awg.H4,
		custom:   []string{cfg.Awg.I1, cfg.Awg.I2, cfg.Awg.I3, cfg.Awg.I4, cfg.Awg.I5},
	}
}

func (b *reservedBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	funcs, actual, err := b.inner.Open(port)
	if err != nil {
		return funcs, actual, err
	}
	normalized := make([]conn.ReceiveFunc, len(funcs))
	for i, fn := range funcs {
		inner := fn
		normalized[i] = func(packets [][]byte, sizes []int, eps []conn.Endpoint) (int, error) {
			n, rerr := inner(packets, sizes, eps)
			if rerr != nil || !b.enabled || b.reserved == ([3]byte{}) {
				return n, rerr
			}
			for j := 0; j < n && j < len(packets); j++ {
				b.normalizeIncoming(packets[j][:sizes[j]])
			}
			return n, rerr
		}
	}
	return normalized, actual, err
}

func (b *reservedBind) normalizeIncoming(pkt []byte) {
	if len(pkt) < 4 {
		return
	}
	if pkt[1] != b.reserved[0] || pkt[2] != b.reserved[1] || pkt[3] != b.reserved[2] {
		return
	}
	if pkt[0] == byte(b.h2) || pkt[0] == byte(b.h4) {
		pkt[1], pkt[2], pkt[3] = 0, 0, 0
	}
}

func (b *reservedBind) Close() error { return b.inner.Close() }

func (b *reservedBind) SetMark(mark uint32) error { return b.inner.SetMark(mark) }

func (b *reservedBind) ParseEndpoint(s string) (conn.Endpoint, error) {
	return b.inner.ParseEndpoint(s)
}

func (b *reservedBind) BatchSize() int { return b.inner.BatchSize() }

func (b *reservedBind) Prime(endpoint string) { b.inner.Prime(endpoint) }

func (b *reservedBind) PrimeBatch(endpoints []string) { b.inner.PrimeBatch(endpoints) }

func (b *reservedBind) Send(bufs [][]byte, endpoint conn.Endpoint) error {
	stampOn := b.enabled && len(b.reserved) == 3
	prepend := b.stealth && b.hasInitiation(bufs)
	if !stampOn && !prepend {
		return b.inner.Send(bufs, endpoint)
	}
	out := make([][]byte, 0, len(bufs)+8)
	if prepend {
		seed := seed64()
		out = append(out, buildCustomDecoys(b.custom, seed)...)
		out = append(out, buildStealthDecoys(b.preset, b.jc, b.jmin, b.jmax, seed)...)
	}
	for _, pkt := range bufs {
		if stampOn {
			pkt = b.stamp(pkt)
		}
		out = append(out, pkt)
	}
	return b.inner.Send(out, endpoint)
}

func (b *reservedBind) hasInitiation(bufs [][]byte) bool {
	if b.h1 == 0 {
		return false
	}
	for _, pkt := range bufs {
		if len(pkt) < b.s1+initiationPacketSize {
			continue
		}
		if binary.LittleEndian.Uint32(pkt[b.s1:b.s1+4]) == b.h1 {
			return true
		}
	}
	return false
}

func (b *reservedBind) stamp(pkt []byte) []byte {
	if b.reserved == ([3]byte{}) {
		return pkt
	}
	if b.h1 == 1 && b.s1 >= 0 && len(pkt) >= b.s1+initiationPacketSize &&
		binary.LittleEndian.Uint32(pkt[b.s1:b.s1+4]) == 1 {
		return stampReservedAt(pkt, b.s1, b.reserved)
	}
	if b.h4 == 4 && b.s4 >= 0 && len(pkt) >= b.s4+transportPacketMin &&
		binary.LittleEndian.Uint32(pkt[b.s4:b.s4+4]) == 4 {
		return stampReservedAt(pkt, b.s4, b.reserved)
	}
	return pkt
}

func stampReservedAt(pkt []byte, offset int, reserved [3]byte) []byte {
	cp := append([]byte(nil), pkt...)
	cp[offset+1] = reserved[0]
	cp[offset+2] = reserved[1]
	cp[offset+3] = reserved[2]
	return cp
}

func stampReservedPacket(pkt []byte, reserved [3]byte) []byte {
	if len(pkt) < 4 || pkt[0] != 1 {
		return pkt
	}
	return stampReservedAt(pkt, 0, reserved)
}

var _ conn.Bind = (*reservedBind)(nil)
