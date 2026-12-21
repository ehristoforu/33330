package awgmode

import (
	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
)

type reservedBind struct {
	inner    conn.Bind
	reserved [3]byte
	enabled  bool
}

func newReservedBind(reserved [3]byte, enabled bool) conn.Bind {
	return &reservedBind{inner: conn.NewDefaultBind(), reserved: reserved, enabled: enabled}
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

func (b *reservedBind) Send(bufs [][]byte, endpoint conn.Endpoint) error {
	if !b.enabled || len(b.reserved) != 3 {
		return b.inner.Send(bufs, endpoint)
	}
	out := make([][]byte, len(bufs))
	copies := make([][]byte, 0, len(bufs))
	for i, pkt := range bufs {
		if len(pkt) >= 4 && pkt[0] == 1 {
			cp := append([]byte(nil), pkt...)
			cp[1] = b.reserved[0]
			cp[2] = b.reserved[1]
			cp[3] = b.reserved[2]
			copies = append(copies, cp)
			out[i] = cp
		} else {
			out[i] = pkt
		}
	}
	return b.inner.Send(out, endpoint)
}

func stampReservedPacket(pkt []byte, reserved [3]byte) []byte {
	if len(pkt) < 4 || pkt[0] != 1 {
		return pkt
	}
	cp := append([]byte(nil), pkt...)
	cp[1] = reserved[0]
	cp[2] = reserved[1]
	cp[3] = reserved[2]
	return cp
}

var _ conn.Bind = (*reservedBind)(nil)
