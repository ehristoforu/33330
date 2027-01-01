package awgmode

import (
	"net"
	"net/netip"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"golang.org/x/net/ipv6"
	"golang.org/x/sys/unix"
)

func (b *udpBind) SetMark(mark uint32) error {
	if mark == 0 {
		return nil
	}
	b.mu.Lock()
	c := b.conn
	b.mu.Unlock()
	if c == nil {
		return nil
	}
	sc, err := c.SyscallConn()
	if err != nil {
		return err
	}
	var opErr error
	if err := sc.Control(func(fd uintptr) {
		opErr = unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_MARK, int(mark))
	}); err != nil {
		return err
	}
	return opErr
}

func (b *udpBind) Send(bufs [][]byte, endpoint conn.Endpoint) error {
	ue, ok := endpoint.(*udpEndpoint)
	if !ok {
		return conn.ErrWrongEndpointType
	}
	b.mu.Lock()
	c := b.conn
	br := b.batch
	b.mu.Unlock()
	if c == nil || br == nil {
		return net.ErrClosed
	}
	if len(bufs) == 0 {
		return nil
	}
	holder := b.msgPool.Get().(*[]ipv6.Message)
	msgs := (*holder)[:len(bufs)]
	ua := net.UDPAddrFromAddrPort(ue.addr)
	for i, pkt := range bufs {
		msgs[i].Buffers = [][]byte{pkt}
		msgs[i].OOB = nil
		msgs[i].Addr = ua
	}
	start := 0
	var err error
	for start < len(msgs) {
		var n int
		n, err = br.WriteBatch(msgs[start:], 0)
		if err != nil || n <= 0 {
			break
		}
		start += n
	}
	for i := range msgs {
		msgs[i].Buffers = nil
		msgs[i].Addr = nil
	}
	b.msgPool.Put(holder)
	if err != nil {
		return err
	}
	if start < len(bufs) {
		for _, pkt := range bufs[start:] {
			if _, werr := c.WriteToUDPAddrPort(pkt, ue.addr); werr != nil {
				return werr
			}
		}
	}
	return nil
}

func (b *udpBind) ParseEndpoint(s string) (conn.Endpoint, error) {
	ap, err := resolveUDPEndpoint(s)
	if err != nil {
		return nil, err
	}
	b.mu.Lock()
	b.target = ap
	b.mu.Unlock()
	return b.endpointFor(ap), nil
}

func (b *udpBind) BatchSize() int { return conn.IdealBatchSize }

func (b *udpBind) Prime(endpoint string) {
	ap, err := resolveUDPEndpoint(endpoint)
	if err != nil {
		return
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	b.primeLocked(ap)
}

func (b *udpBind) PrimeBatch(endpoints []string) {
	aps := make([]netip.AddrPort, 0, len(endpoints))
	for _, ep := range endpoints {
		ap, err := resolveUDPEndpoint(ep)
		if err == nil {
			aps = append(aps, ap)
		}
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, ap := range aps {
		b.primeLocked(ap)
	}
}
