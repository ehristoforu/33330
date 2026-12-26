package baseengine

import (
	"context"
	"errors"
	"fmt"
	"net/netip"
	"os"
	"sync"
	"time"

	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/waiter"
)

var virtualDNSAddr = netip.MustParseAddr("198.18.0.2")

const maxTunMSS = 1140

type tunRuntime struct {
	e       *Engine
	file    *os.File
	ep      *channel.Endpoint
	stack   *stack.Stack
	ctx     context.Context
	cancel  context.CancelFunc
	wg      sync.WaitGroup
	writeMu sync.Mutex
}

func startTUN(e *Engine, file *os.File) (*tunRuntime, error) {
	mtu := e.cfg.MTU
	if mtu < 1280 {
		mtu = 1280
	}
	opts := stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol},
	}
	s := stack.New(opts)
	sack := tcpip.TCPSACKEnabled(true)
	if err := s.SetTransportProtocolOption(tcp.ProtocolNumber, &sack); err != nil {
		return nil, fmt.Errorf("base: tcp sack: %v", err)
	}
	ep := channel.New(2048, uint32(mtu), "")
	if err := s.CreateNIC(1, ep); err != nil {
		s.Close()
		return nil, fmt.Errorf("base: create nic: %v", err)
	}
	_ = s.SetPromiscuousMode(1, true)
	_ = s.SetSpoofing(1, true)
	_ = s.AddProtocolAddress(1, tcpip.ProtocolAddress{
		Protocol:          ipv4.ProtocolNumber,
		AddressWithPrefix: tcpip.AddrFrom4([4]byte{198, 18, 0, 1}).WithPrefix(),
	}, stack.AddressProperties{})
	_ = s.AddProtocolAddress(1, tcpip.ProtocolAddress{
		Protocol:          ipv6.ProtocolNumber,
		AddressWithPrefix: tcpip.AddrFrom16([16]byte{0xfc, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}).WithPrefix(),
	}, stack.AddressProperties{})
	s.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: 1},
		{Destination: header.IPv6EmptySubnet, NIC: 1},
	})
	ctx, cancel := context.WithCancel(e.ctx)
	t := &tunRuntime{e: e, file: file, ep: ep, stack: s, ctx: ctx, cancel: cancel}
	fwd := tcp.NewForwarder(s, 0, e.cfg.MaxOpen, func(r *tcp.ForwarderRequest) {
		id := r.ID()
		var wq waiter.Queue
		endpoint, err := r.CreateEndpoint(&wq)
		if err != nil {
			r.Complete(true)
			return
		}
		r.Complete(false)
		conn := gonet.NewTCPConn(&wq, endpoint)
		dst := tcpipToNetip(id.LocalAddress)
		target := targetAddr{IP: dst, Port: int(id.LocalPort), VirtualDNS: dst == virtualDNSAddr}
		e.proxyConn(conn, target)
	})
	s.SetTransportProtocolHandler(tcp.ProtocolNumber, fwd.HandlePacket)
	t.wg.Add(2)
	go t.readLoop()
	go t.writeLoop()
	e.triggerYouTubeRescue()
	e.logf("TUN готов · MTU %d · DNS 198.18.0.2", mtu)
	return t, nil
}

func (t *tunRuntime) close() {
	t.cancel()
	_ = t.file.Close()
	t.stack.RemoveNIC(1)
	t.stack.Close()
	t.ep.Close()
	done := make(chan struct{})
	go func() {
		t.wg.Wait()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(500 * time.Millisecond):
	}
}

func (t *tunRuntime) writePacket(pkt []byte) {
	if len(pkt) == 0 {
		return
	}
	t.writeMu.Lock()
	_, _ = t.file.Write(pkt)
	t.writeMu.Unlock()
}

func (t *tunRuntime) writeLoop() {
	defer t.wg.Done()
	for {
		pkt := t.ep.ReadContext(t.ctx)
		if pkt == nil {
			if t.ctx.Err() != nil {
				return
			}
			continue
		}
		view := pkt.ToView()
		pkt.DecRef()
		data := view.AsSlice()
		if len(data) > 0 {
			t.writePacket(data)
		}
		view.Release()
	}
}

func (t *tunRuntime) readLoop() {
	defer t.wg.Done()
	buf := make([]byte, 65535)
	for {
		n, err := t.file.Read(buf)
		if err != nil {
			if t.e.ctx.Err() == nil && !errors.Is(err, os.ErrClosed) {
				t.e.logf("TUN чтение: %v", err)
				go t.e.Stop()
			}
			t.cancel()
			return
		}
		if n <= 0 {
			continue
		}
		pkt := buf[:n]
		if len(pkt) < 1 {
			continue
		}
		version := pkt[0] >> 4
		if version == 6 && !t.e.cfg.IPv6 {
			if reply := buildICMPv6PortUnreachable(pkt); reply != nil {
				t.writePacket(reply)
			}
			continue
		}
		if isUDPIPv4OrV6(pkt) {
			t.handleUDP(pkt)
			continue
		}
		clampMSSInTCPPacket(pkt, maxTunMSS)
		if version != 4 && version != 6 {
			continue
		}
		data := append([]byte(nil), pkt...)
		pb := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(data)})
		switch version {
		case 4:
			t.ep.InjectInbound(header.IPv4ProtocolNumber, pb)
		case 6:
			t.ep.InjectInbound(header.IPv6ProtocolNumber, pb)
		}
		pb.DecRef()
	}
}
