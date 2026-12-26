package awgmode

import (
	"crypto/rand"
	"encoding/binary"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"golang.org/x/net/ipv4"
	"golang.org/x/net/ipv6"
	"golang.org/x/sys/unix"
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

var _ conn.Bind = (*udpBind)(nil)
