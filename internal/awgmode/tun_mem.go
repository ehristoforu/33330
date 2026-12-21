package awgmode

import (
	"context"
	"fmt"
	"os"
	"sync"

	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
)

type memTun struct {
	ep     *channel.Endpoint
	mtu    int
	ev     chan tun.Event
	ctx    context.Context
	cancel context.CancelFunc
	once   sync.Once
}

func newMemTun(parent context.Context, ep *channel.Endpoint, mtu int) *memTun {
	ctx, cancel := context.WithCancel(parent)
	ev := make(chan tun.Event, 4)
	ev <- tun.EventUp
	return &memTun{ep: ep, mtu: mtu, ev: ev, ctx: ctx, cancel: cancel}
}

func (m *memTun) File() *os.File { return nil }

func (m *memTun) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	if len(bufs) == 0 {
		return 0, fmt.Errorf("awg dialer: empty read buffer")
	}
	for {
		pkt := m.ep.ReadContext(m.ctx)
		if pkt == nil {
			if m.ctx.Err() != nil {
				return 0, os.ErrClosed
			}
			continue
		}
		view := pkt.ToView()
		pkt.DecRef()
		data := view.AsSlice()
		need := len(data)
		if need == 0 || len(bufs[0]) < offset+need {
			view.Release()
			continue
		}
		copy(bufs[0][offset:], data)
		view.Release()
		if len(sizes) > 0 {
			sizes[0] = need
		}
		return 1, nil
	}
}

func (m *memTun) Write(bufs [][]byte, offset int) (int, error) {
	if m.ctx.Err() != nil {
		return 0, os.ErrClosed
	}
	written := 0
	for _, b := range bufs {
		if len(b) <= offset {
			continue
		}
		data := append([]byte(nil), b[offset:]...)
		if len(data) == 0 {
			continue
		}
		pb := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(data)})
		switch data[0] >> 4 {
		case 4:
			m.ep.InjectInbound(header.IPv4ProtocolNumber, pb)
		case 6:
			m.ep.InjectInbound(header.IPv6ProtocolNumber, pb)
		}
		pb.DecRef()
		written++
	}
	return written, nil
}

func (m *memTun) MTU() (int, error)     { return m.mtu, nil }
func (m *memTun) Name() (string, error) { return "warp", nil }
func (m *memTun) Events() <-chan tun.Event {
	return m.ev
}
func (m *memTun) BatchSize() int { return 1 }

func (m *memTun) Close() error {
	m.once.Do(func() {
		m.cancel()
		close(m.ev)
	})
	return nil
}

var _ tun.Device = (*memTun)(nil)
