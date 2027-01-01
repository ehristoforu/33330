package baseengine

import (
	"context"
	"net"
	"net/netip"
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
