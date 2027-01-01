package obfs

import (
	"net"
	"net/netip"
	"sync"
	"time"

	M "github.com/sagernet/sing/common/metadata"
)

// keepMasking sends the STUN binding requests a call keeps up while the session lives.
func keepMasking(codec wireGuardCodec, done <-chan struct{}, send func([]byte)) {
	interval := codec.timerInterval()
	if interval == 0 {
		return
	}
	go func() {
		ticker := time.NewTicker(time.Duration(interval) * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				send(stunBindingRequestPacket())
			}
		}
	}()
}

func startsHandshake(codec wireGuardCodec, packet []byte) bool {
	c, ok := codec.(*clusterM)
	return ok && c.masking != maskNone && len(packet) >= 4 && packet[0] == wgHandshake && packet[1]|packet[2]|packet[3] == 0
}

// obfsConn wraps a connected UDP socket (the endpoint's single-peer bind).
type obfsConn struct {
	net.Conn
	codec     wireGuardCodec
	done      chan struct{}
	closeOnce sync.Once
	timerOnce sync.Once
	buf       []byte
}

func newObfsConn(conn net.Conn, codec wireGuardCodec) *obfsConn {
	return &obfsConn{Conn: conn, codec: codec, done: make(chan struct{}), buf: make([]byte, 65535)}
}

func (c *obfsConn) Write(b []byte) (int, error) {
	if startsHandshake(c.codec, b) {
		if _, err := c.Conn.Write(stunBindingRequestPacket()); err != nil {
			return 0, err
		}
		c.timerOnce.Do(func() { keepMasking(c.codec, c.done, func(p []byte) { _, _ = c.Conn.Write(p) }) })
	}
	if out := c.codec.encode(b); out != nil {
		if _, err := c.Conn.Write(out); err != nil {
			return 0, err
		}
	}
	return len(b), nil
}

func (c *obfsConn) Read(b []byte) (int, error) {
	buf := c.buf
	for {
		n, err := c.Conn.Read(buf)
		if err != nil {
			return 0, err
		}
		from, _ := netip.ParseAddrPort(c.Conn.RemoteAddr().String())
		packet, reply := c.codec.decode(buf[:n], from)
		if reply != nil {
			_, _ = c.Conn.Write(reply)
		}
		if packet != nil {
			return copy(b, packet), nil
		}
	}
}

func (c *obfsConn) Close() error {
	c.closeOnce.Do(func() { close(c.done) })
	return c.Conn.Close()
}

// obfsPacketConn wraps an unconnected UDP socket (the bind used with several peers).
type obfsPacketConn struct {
	net.PacketConn
	codec     wireGuardCodec
	done      chan struct{}
	closeOnce sync.Once
	peers     sync.Map
	buf       []byte
}

func newObfsPacketConn(conn net.PacketConn, codec wireGuardCodec) *obfsPacketConn {
	return &obfsPacketConn{PacketConn: conn, codec: codec, done: make(chan struct{}), buf: make([]byte, 65535)}
}

func (c *obfsPacketConn) WriteTo(b []byte, addr net.Addr) (int, error) {
	if startsHandshake(c.codec, b) {
		if _, err := c.PacketConn.WriteTo(stunBindingRequestPacket(), addr); err != nil {
			return 0, err
		}
		if _, loaded := c.peers.LoadOrStore(addr.String(), struct{}{}); !loaded {
			keepMasking(c.codec, c.done, func(p []byte) { _, _ = c.PacketConn.WriteTo(p, addr) })
		}
	}
	if out := c.codec.encode(b); out != nil {
		if _, err := c.PacketConn.WriteTo(out, addr); err != nil {
			return 0, err
		}
	}
	return len(b), nil
}

func (c *obfsPacketConn) ReadFrom(b []byte) (int, net.Addr, error) {
	buf := c.buf
	for {
		n, addr, err := c.PacketConn.ReadFrom(buf)
		if err != nil {
			return 0, nil, err
		}
		from := M.SocksaddrFromNet(addr).Unwrap().AddrPort()
		packet, reply := c.codec.decode(buf[:n], from)
		if reply != nil {
			_, _ = c.PacketConn.WriteTo(reply, addr)
		}
		if packet != nil {
			return copy(b, packet), addr, nil
		}
	}
}

func (c *obfsPacketConn) Close() error {
	c.closeOnce.Do(func() { close(c.done) })
	return c.PacketConn.Close()
}
