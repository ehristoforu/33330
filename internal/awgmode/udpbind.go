package awgmode

import (
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"sync"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"golang.org/x/net/ipv4"
	"golang.org/x/net/ipv6"
)

type udpEndpoint struct {
	addr netip.AddrPort
	raw  string
}

func (e *udpEndpoint) ClearSrc()           {}
func (e *udpEndpoint) SrcToString() string { return "" }
func (e *udpEndpoint) SrcIP() netip.Addr   { return netip.Addr{} }
func (e *udpEndpoint) DstIP() netip.Addr   { return e.addr.Addr() }
func (e *udpEndpoint) DstToString() string { return e.raw }
func (e *udpEndpoint) DstToBytes() []byte {
	raw, _ := e.addr.MarshalBinary()
	return raw
}

type batchUDP interface {
	ReadBatch([]ipv6.Message, int) (int, error)
	WriteBatch([]ipv6.Message, int) (int, error)
}

const udpSocketBuffer = 4 << 20

type udpBind struct {
	mu      sync.Mutex
	conn    *net.UDPConn
	batch   batchUDP
	target  netip.AddrPort
	epMu    sync.Mutex
	eps     map[netip.AddrPort]*udpEndpoint
	msgPool *sync.Pool
}

func newUDPBind() *udpBind {
	pool := &sync.Pool{}
	pool.New = func() any {
		msgs := make([]ipv6.Message, conn.IdealBatchSize)
		return &msgs
	}
	return &udpBind{eps: make(map[netip.AddrPort]*udpEndpoint), msgPool: pool}
}

func resolveUDPEndpoint(raw string) (netip.AddrPort, error) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return netip.AddrPort{}, fmt.Errorf("empty endpoint")
	}
	if ap, err := netip.ParseAddrPort(s); err == nil {
		return canonicalAddrPort(ap), nil
	}
	ua, err := net.ResolveUDPAddr("udp", s)
	if err != nil {
		return netip.AddrPort{}, err
	}
	return canonicalAddrPort(ua.AddrPort()), nil
}

func canonicalAddrPort(ap netip.AddrPort) netip.AddrPort {
	if ap.Addr().Is4In6() {
		return netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port())
	}
	return ap
}

func (b *udpBind) endpointFor(ap netip.AddrPort) *udpEndpoint {
	ap = canonicalAddrPort(ap)
	b.epMu.Lock()
	defer b.epMu.Unlock()
	if ep, ok := b.eps[ap]; ok {
		return ep
	}
	ep := &udpEndpoint{addr: ap, raw: ap.String()}
	b.eps[ap] = ep
	return ep
}

func (b *udpBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.conn != nil {
		return nil, 0, conn.ErrBindAlreadyOpen
	}
	network := "udp4"
	if b.target.IsValid() && b.target.Addr().Is6() {
		network = "udp6"
	}
	c, err := net.ListenUDP(network, &net.UDPAddr{Port: int(port)})
	if err != nil {
		return nil, 0, err
	}
	if rawConn, rawErr := c.SyscallConn(); rawErr == nil {
		var socketFD int = -1
		_ = rawConn.Control(func(fd uintptr) { socketFD = int(fd) })
		protectSocket(socketFD)
	}
	_ = c.SetReadBuffer(udpSocketBuffer)
	_ = c.SetWriteBuffer(udpSocketBuffer)
	b.conn = c
	if network == "udp6" {
		b.batch = ipv6.NewPacketConn(c)
	} else {
		b.batch = ipv4.NewPacketConn(c)
	}
	b.primeLocked(b.target)
	actual := uint16(c.LocalAddr().(*net.UDPAddr).Port)
	fn := func(packets [][]byte, sizes []int, eps []conn.Endpoint) (int, error) {
		if len(packets) == 0 {
			return 0, nil
		}
		b.mu.Lock()
		br := b.batch
		b.mu.Unlock()
		if br == nil {
			return 0, net.ErrClosed
		}
		holder := b.msgPool.Get().(*[]ipv6.Message)
		msgs := (*holder)[:len(packets)]
		for i := range msgs {
			msgs[i].Buffers = [][]byte{packets[i]}
			msgs[i].OOB = nil
			msgs[i].Addr = nil
			msgs[i].N = 0
			msgs[i].NN = 0
			msgs[i].Flags = 0
		}
		n, err := br.ReadBatch(msgs, 0)
		if err != nil {
			for i := range msgs {
				msgs[i].Buffers = nil
				msgs[i].Addr = nil
			}
			b.msgPool.Put(holder)
			if errors.Is(err, net.ErrClosed) {
				return 0, net.ErrClosed
			}
			return 0, err
		}
		for i := 0; i < n && i < len(packets); i++ {
			size := msgs[i].N
			if len(sizes) > i {
				sizes[i] = size
			}
			if len(eps) > i {
				ua, ok := msgs[i].Addr.(*net.UDPAddr)
				if ok {
					eps[i] = b.endpointFor(ua.AddrPort())
				}
			}
		}
		for i := range msgs {
			msgs[i].Buffers = nil
			msgs[i].Addr = nil
		}
		b.msgPool.Put(holder)
		return n, nil
	}
	return []conn.ReceiveFunc{fn}, actual, nil
}

func (b *udpBind) Close() error {
	b.mu.Lock()
	defer b.mu.Unlock()
	c := b.conn
	b.conn = nil
	b.batch = nil
	if c == nil {
		return nil
	}
	return c.Close()
}

var _ conn.Bind = (*udpBind)(nil)
