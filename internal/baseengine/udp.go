package baseengine

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"
)

type udpFlowKey struct {
	src netip.AddrPort
	dst netip.AddrPort
}

type udpFlow struct {
	key    udpFlowKey
	conn   net.Conn
	group  *Group
	mu     sync.Mutex
	last   time.Time
	closed bool
}

type udpManager struct {
	cfg    *Config
	e      *Engine
	ctx    context.Context
	cancel context.CancelFunc
	mu     sync.Mutex
	flows  map[udpFlowKey]*udpFlow
}

func newUDPManager(cfg *Config, e *Engine) *udpManager {
	ctx, cancel := context.WithCancel(e.ctx)
	return &udpManager{
		cfg:    cfg,
		e:      e,
		ctx:    ctx,
		cancel: cancel,
		flows:  make(map[udpFlowKey]*udpFlow),
	}
}

func (m *udpManager) close() {
	m.cancel()
	m.mu.Lock()
	for _, f := range m.flows {
		f.mu.Lock()
		f.closed = true
		if f.conn != nil {
			_ = f.conn.Close()
		}
		f.mu.Unlock()
	}
	m.flows = make(map[udpFlowKey]*udpFlow)
	m.mu.Unlock()
}

func (m *udpManager) handlePacket(src netip.Addr, srcPort uint16, dst netip.Addr, dstPort uint16, payload []byte, write func([]byte)) bool {
	if !m.cfg.UDP || len(payload) == 0 {
		return false
	}
	m.e.stats.udpPacket()
	srcAP := netip.AddrPortFrom(src.Unmap(), srcPort)
	dstAP := netip.AddrPortFrom(dst.Unmap(), dstPort)
	key := udpFlowKey{src: srcAP, dst: dstAP}
	m.mu.Lock()
	flow, ok := m.flows[key]
	if !ok {
		flow = m.createFlow(key, payload, write)
		if flow != nil {
			m.flows[key] = flow
		}
	}
	m.mu.Unlock()
	if flow == nil {
		return false
	}
	if flow.group != nil && (flow.group.RST || flow.group.DropQuic) {
		m.sendFlow(flow, payload)
		return true
	}
	m.sendFlow(flow, payload)
	return false
}

func (m *udpManager) createFlow(key udpFlowKey, payload []byte, write func([]byte)) *udpFlow {
	var g *Group
	var conn net.Conn
	decision := routeNone
	action3 := m.e.decideL3("", key.dst.Addr(), int(key.dst.Port()), payload, true)
	if action3 == L3Block {
		m.e.recordFlow("", targetAddr{IP: key.dst.Addr(), Port: int(key.dst.Port())}, "udp", "block", -1)
		return nil
	}
	if action3 == L3Direct {
		decision = routeBypass
	} else if action3 == L3Warp {
		decision = routeWarp
	}
	warp := m.e.warpRouter()
	if decision == routeWarp && warp != nil && warp.dialer != nil && warp.dialer.Ready() {
		ctx, cancel := context.WithTimeout(m.ctx, 6*time.Second)
		wc, err := warp.dialUDP(ctx, key.dst.Addr(), int(key.dst.Port()))
		cancel()
		if err != nil {
			m.e.logLimited("warpudp", "WARP split: UDP %s:%d: %v", key.dst.Addr(), key.dst.Port(), err)
		} else {
			conn = wc
		}
	}
	if conn == nil {
		if decision != routeBypass {
			g = m.e.selectUDPGroup(int(key.dst.Port()), key.dst.Addr(), payload)
			if g != nil && (g.RST || g.DropQuic) {
				action := "quic-drop"
				if g.RST {
					action = "rst"
				}
				m.e.recordFlow("", targetAddr{IP: key.dst.Addr(), Port: int(key.dst.Port())}, "udp", action, groupID(g))
				return &udpFlow{key: key, group: g, last: time.Now()}
			}
		}
		target := key.dst
		if mapped, ok := m.cfg.UDPRedirect[key.dst.String()]; ok {
			if ap, err := netip.ParseAddrPort(mapped); err == nil {
				target = ap
			}
		}
		addr := &net.UDPAddr{IP: net.IP(target.Addr().AsSlice()), Port: int(target.Port())}
		udpConn, err := net.DialUDP("udp", nil, addr)
		if err != nil {
			return nil
		}
		conn = udpConn
	}
	flow := &udpFlow{key: key, conn: conn, group: g, last: time.Now()}
	action := "direct"
	if decision == routeBypass {
		action = "direct-bypass"
	} else if g != nil {
		action = "dpi"
	}
	if decision == routeWarp && conn != nil {
		action = "warp"
	}
	m.e.recordFlow("", targetAddr{IP: key.dst.Addr(), Port: int(key.dst.Port())}, "udp", action, groupID(g))
	if g != nil {
		m.e.stats.groupCall(g.ID)
	}
	go m.readLoop(flow, write)
	return flow
}

func groupID(g *Group) int {
	if g == nil {
		return -1
	}
	return g.ID
}

func (m *udpManager) sendFlow(flow *udpFlow, payload []byte) {
	g := flow.group
	if g != nil {
		if g.RST {
			return
		}
		if g.DropQuic {
			m.e.stats.quicDrop()
			m.e.logLimited("quicdrop", "QUIC: пакет отброшен для перехода на TCP · %s:%d", flow.key.dst.Addr(), flow.key.dst.Port())
			return
		}
	}
	flow.mu.Lock()
	if flow.closed {
		flow.mu.Unlock()
		return
	}
	flow.last = time.Now()
	conn := flow.conn
	flow.mu.Unlock()
	if g == nil {
		if _, err := conn.Write(payload); err == nil {
			m.e.stats.addTx(len(payload))
		}
		return
	}
	udpConn, _ := conn.(*net.UDPConn)
	if udpConn != nil && g.UDPFake > 0 {
		fake := g.FakeData
		if len(fake) == 0 {
			fake = make([]byte, 64)
		}
		m.sendUDPFake(udpConn, g, flow.key.dst.Addr(), fake, g.UDPFake)
	}
	if udpConn != nil && g.UDPFake2 > 0 && len(g.FakeData2) > 0 {
		m.sendUDPFake(udpConn, g, flow.key.dst.Addr(), g.FakeData2, g.UDPFake2)
	}
	if g.QuicUpgrade {
		if up := buildQUICV2Upgrade(payload); len(up) > 0 {
			if _, err := conn.Write(up); err == nil {
				m.e.stats.addTx(len(up))
			}
		}
	}
	out := payload
	if (g.UDPPadInc > 0 || g.UDPPadMin > 0) && len(payload) > 0 && len(payload) < 1450 {
		target := len(payload) + g.UDPPadInc
		if g.UDPPadMin > 0 && target < g.UDPPadMin {
			target = g.UDPPadMin
		}
		maxCap := g.UDPPadMax
		if maxCap <= 0 || maxCap > 1450 {
			maxCap = 1450
		}
		if target > maxCap {
			target = maxCap
		}
		if target > len(payload) {
			padded := make([]byte, target)
			copy(padded, payload)
			out = padded
		}
	}
	if _, err := conn.Write(out); err == nil {
		m.e.stats.addTx(len(out))
	}
}

func (m *udpManager) sendUDPFake(conn *net.UDPConn, g *Group, dst netip.Addr, fake []byte, count int) {
	if count <= 0 || len(fake) == 0 {
		return
	}
	ttl := m.e.fakeTTL(g, dst, true)
	if ttl > 0 {
		setUDPTTL(conn, ttl)
	}
	for i := 0; i < count; i++ {
		buf := fake
		if g.QuicRand && isQUICInitial(fake) {
			buf = append([]byte(nil), fake...)
			randomizeQUICInitial(buf)
		}
		if _, err := conn.Write(buf); err == nil {
			m.e.stats.addTx(len(buf))
		}
	}
	if ttl > 0 {
		setUDPTTL(conn, m.cfg.DefTTL)
	}
}

func setUDPTTL(conn *net.UDPConn, ttl int) {
	if conn == nil || ttl <= 0 || ttl > 255 {
		return
	}
	raw, err := conn.SyscallConn()
	if err != nil {
		return
	}
	_ = raw.Control(func(fd uintptr) {
		_ = setTTLFD(int(fd), ttl)
	})
}

func (m *udpManager) readLoop(flow *udpFlow, write func([]byte)) {
	buf := make([]byte, 65535)
	for {
		_ = flow.conn.SetReadDeadline(time.Now().Add(60 * time.Second))
		n, err := flow.conn.Read(buf)
		if err != nil {
			var ne net.Error
			if errors.As(err, &ne) && ne.Timeout() {
				flow.mu.Lock()
				idle := time.Since(flow.last) >= 60*time.Second
				closed := flow.closed
				flow.mu.Unlock()
				if idle || closed {
					break
				}
				continue
			}
			break
		}
		if n <= 0 {
			continue
		}
		m.e.stats.addRx(n)
		flow.mu.Lock()
		flow.last = time.Now()
		flow.mu.Unlock()
		pkt := buildUDPPacket(flow.key.dst.Addr(), flow.key.dst.Port(), flow.key.src.Addr(), flow.key.src.Port(), buf[:n])
		if pkt != nil {
			write(pkt)
		}
	}
	flow.mu.Lock()
	flow.closed = true
	_ = flow.conn.Close()
	flow.mu.Unlock()
	m.mu.Lock()
	if current, ok := m.flows[flow.key]; ok && current == flow {
		delete(m.flows, flow.key)
	}
	m.mu.Unlock()
}

func (e *Engine) udpRoundTrip(host string, port int, payload []byte) ([]byte, error) {
	if port <= 0 || port > 65535 {
		return nil, errors.New("invalid udp port")
	}
	addr, err := net.ResolveUDPAddr("udp", net.JoinHostPort(host, strconv.Itoa(port)))
	if err != nil {
		return nil, err
	}
	conn, err := net.DialUDP("udp", nil, addr)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(4 * time.Second))
	if _, err := conn.Write(payload); err != nil {
		return nil, err
	}
	buf := make([]byte, 65535)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return append([]byte(nil), buf[:n]...), nil
}
