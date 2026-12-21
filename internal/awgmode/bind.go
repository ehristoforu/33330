package awgmode

import (
	"encoding/binary"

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
	s1       int
	s4       int
	h1       uint32
	h4       uint32
}

func newReservedBind(cfg Config) *reservedBind {
	return &reservedBind{
		inner:    newUDPBind(),
		reserved: cfg.ReservedBytes(),
		enabled:  cfg.HasReserved(),
		s1:       cfg.Awg.S1,
		s4:       cfg.Awg.S4,
		h1:       cfg.Awg.H1,
		h4:       cfg.Awg.H4,
	}
}

func (b *reservedBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	return b.inner.Open(port)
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
	if !b.enabled || len(b.reserved) != 3 {
		return b.inner.Send(bufs, endpoint)
	}
	out := make([][]byte, len(bufs))
	for i, pkt := range bufs {
		out[i] = b.stamp(pkt)
	}
	return b.inner.Send(out, endpoint)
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
