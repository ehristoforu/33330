package baseengine

import (
	"encoding/binary"
	"net/netip"
	"sync"
	"time"

	"golang.org/x/sys/unix"
)

type autoTTLEntry struct {
	inTTL    int
	expireAt time.Time
}

type autoTTLCache struct {
	mu      sync.Mutex
	entries map[netip.Addr]autoTTLEntry
	probing map[netip.Addr]bool
	stats   *Stats
	stop    chan struct{}
}

func newAutoTTLCache(stats *Stats) *autoTTLCache {
	return &autoTTLCache{
		entries: make(map[netip.Addr]autoTTLEntry),
		probing: make(map[netip.Addr]bool),
		stats:   stats,
		stop:    make(chan struct{}),
	}
}

func (a *autoTTLCache) close() {
	select {
	case <-a.stop:
	default:
		close(a.stop)
	}
}

func (a *autoTTLCache) ttlFor(dst netip.Addr, g *Group, isUDP bool) int {
	fallback := g.TTL
	if fallback <= 0 {
		fallback = DefaultTTL
	}
	if g.AutoTTLDelta <= 0 || !dst.IsValid() {
		return fallback
	}
	if isUDP && g.UDPTTL == 0 {
		return 0
	}
	addr := dst.Unmap()
	now := time.Now()
	a.mu.Lock()
	entry, ok := a.entries[addr]
	a.mu.Unlock()
	if ok {
		if now.Before(entry.expireAt) {
			if entry.inTTL > 0 {
				a.stats.autoTTLHit()
				return calcAutoTTL(entry.inTTL, g.AutoTTLDelta, g.AutoTTLMin, g.AutoTTLMax)
			}
			return fallback
		}
	}
	a.startProbe(addr)
	low := g.AutoTTLMin
	if low < 2 {
		low = 2
	}
	high := g.AutoTTLMax
	if high < low {
		high = low
	}
	safe := 4
	if safe < low {
		safe = low
	}
	if safe > high {
		safe = high
	}
	return safe
}

func calcAutoTTL(inTTL, delta, minTTL, maxTTL int) int {
	if inTTL <= 0 || inTTL > 255 {
		return 1
	}
	initTTL := 255
	if inTTL <= 64 {
		initTTL = 64
	} else if inTTL <= 128 {
		initTTL = 128
	}
	hops := initTTL - inTTL
	if hops <= 1 {
		return 1
	}
	asym := inTTL >= 65 && inTTL <= 128
	effDelta := delta
	if asym {
		effDelta += 2
	}
	effMax := maxTTL
	if effMax <= 0 {
		effMax = 16
	}
	if inTTL >= 118 && inTTL <= 128 {
		if effMax > 4 {
			effMax = 4
		}
	} else if asym && effMax > 5 {
		effMax = 5
	}
	low := minTTL
	if low < 1 {
		low = 1
	}
	high := effMax
	if high < low {
		high = low
	}
	ttl := hops - effDelta
	if ttl < low {
		ttl = low
	}
	if ttl > high {
		ttl = high
	}
	if ttl < 1 {
		ttl = 1
	}
	if ttl > 255 {
		ttl = 255
	}
	return ttl
}

func (a *autoTTLCache) startProbe(addr netip.Addr) {
	a.mu.Lock()
	if a.probing[addr] {
		a.mu.Unlock()
		return
	}
	a.probing[addr] = true
	a.mu.Unlock()
	go func() {
		inTTL, err := probeIncomingTTL(addr, 500*time.Millisecond)
		a.mu.Lock()
		delete(a.probing, addr)
		if err != nil || inTTL <= 0 {
			a.entries[addr] = autoTTLEntry{inTTL: -1, expireAt: time.Now().Add(60 * time.Second)}
		} else {
			a.entries[addr] = autoTTLEntry{inTTL: inTTL, expireAt: time.Now().Add(600 * time.Second)}
		}
		a.mu.Unlock()
	}()
}

func probeIncomingTTL(dst netip.Addr, timeout time.Duration) (int, error) {
	family := unix.AF_INET
	proto := unix.IPPROTO_ICMP
	var sockaddr unix.Sockaddr
	isV4 := dst.Is4()
	if isV4 {
		a4 := dst.As4()
		sockaddr = &unix.SockaddrInet4{Addr: a4}
	} else {
		family = unix.AF_INET6
		proto = unix.IPPROTO_ICMPV6
		a6 := dst.As16()
		sockaddr = &unix.SockaddrInet6{Addr: a6}
	}
	fd, err := unix.Socket(family, unix.SOCK_DGRAM|unix.SOCK_CLOEXEC, proto)
	if err != nil {
		return 0, err
	}
	defer unix.Close(fd)
	if isV4 {
		_ = unix.SetsockoptInt(fd, unix.IPPROTO_IP, unix.IP_RECVTTL, 1)
	} else {
		_ = unix.SetsockoptInt(fd, unix.IPPROTO_IPV6, unix.IPV6_RECVHOPLIMIT, 1)
	}
	icmpType := byte(8)
	if !isV4 {
		icmpType = 128
	}
	pkt := make([]byte, 16)
	pkt[0] = icmpType
	pkt[1] = 0
	binary.BigEndian.PutUint16(pkt[4:6], uint16(randomInt(0xffff)+1))
	binary.BigEndian.PutUint16(pkt[6:8], 1)
	putChecksum(pkt)
	if err := unix.Sendto(fd, pkt, 0, sockaddr); err != nil {
		return 0, err
	}
	deadline := time.Now().Add(timeout)
	reply := make([]byte, 256)
	oob := make([]byte, 256)
	for time.Now().Before(deadline) {
		left := int(time.Until(deadline).Milliseconds())
		if left <= 0 {
			break
		}
		poll := []unix.PollFd{{Fd: int32(fd), Events: unix.POLLIN}}
		n, err := unix.Poll(poll, left)
		if err != nil || n <= 0 {
			continue
		}
		n, oobn, _, _, err := unix.Recvmsg(fd, reply, oob, unix.MSG_DONTWAIT)
		if err != nil || n < 8 {
			continue
		}
		expected := byte(0)
		if !isV4 {
			expected = 129
		}
		if reply[0] != expected {
			continue
		}
		if ttl := parseTTLControl(oob[:oobn], isV4); ttl > 0 {
			return ttl, nil
		}
	}
	return 0, unix.EAGAIN
}

func parseTTLControl(oob []byte, isV4 bool) int {
	msgs, err := unix.ParseSocketControlMessage(oob)
	if err != nil {
		return 0
	}
	for _, m := range msgs {
		if isV4 {
			if m.Header.Level == unix.IPPROTO_IP && (m.Header.Type == unix.IP_TTL || m.Header.Type == unix.IP_RECVTTL) {
				if len(m.Data) >= 4 {
					v := int(int32(binary.NativeEndian.Uint32(m.Data[:4])))
					if v > 0 {
						return v
					}
				}
				if len(m.Data) >= 1 && int(m.Data[0]) > 0 {
					return int(m.Data[0])
				}
			}
		} else if m.Header.Level == unix.IPPROTO_IPV6 && (m.Header.Type == unix.IPV6_HOPLIMIT || m.Header.Type == unix.IPV6_RECVHOPLIMIT) {
			if len(m.Data) >= 4 {
				v := int(int32(binary.NativeEndian.Uint32(m.Data[:4])))
				if v > 0 {
					return v
				}
			}
			if len(m.Data) >= 1 && int(m.Data[0]) > 0 {
				return int(m.Data[0])
			}
		}
	}
	return 0
}

func putChecksum(pkt []byte) {
	if len(pkt) >= 2 {
		pkt[2] = 0
		pkt[3] = 0
	}
	var sum uint32
	for i := 0; i+1 < len(pkt); i += 2 {
		sum += uint32(binary.BigEndian.Uint16(pkt[i : i+2]))
	}
	if len(pkt)%2 == 1 {
		sum += uint32(pkt[len(pkt)-1]) << 8
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	if len(pkt) >= 2 {
		binary.BigEndian.PutUint16(pkt[2:4], ^uint16(sum))
	}
}
