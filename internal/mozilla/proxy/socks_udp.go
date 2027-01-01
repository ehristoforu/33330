package proxy

import (
	"errors"
	"io"
	"net"
	"net/netip"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// SOCKS5 UDP ASSOCIATE (RFC 1928 7): a client asks over its TCP connection,
// gets the address of a UDP socket, and sends it packets that name their
// destination. Each destination is a flow with a tunnel of its own, opened
// with its first packet. The association ends with the TCP connection.

const (
	socksCmdUDP = 0x03

	// udpFlowIdle closes a destination without packets for this long.
	udpFlowIdle = 2 * time.Minute
	// udpFlowCheck spaces the looks for idle flows.
	udpFlowCheck = 15 * time.Second
	// udpMaxFlows bounds one association's destinations; the one unused for
	// longest makes room for a new one.
	udpMaxFlows = 128
	// udpPending is how many packets wait for a tunnel being opened.
	udpPending = 16
	// udpMaxPacket is the largest UDP packet.
	udpMaxPacket = 65535
	// udpRetryWait is how long a destination's packets are dropped after its
	// tunnel failed, and udpRefusedWait after it was refused, before the next
	// packet tries again.
	udpRetryWait   = 2 * time.Second
	udpRefusedWait = 30 * time.Second
)

// udpAssociation is one client's UDP socket here.
type udpAssociation struct {
	s      *SOCKSServer
	opener udpTunnelOpener
	sock   *net.UDPConn
	// conn is the client's TCP connection, whose end ends the association.
	conn net.Conn
	// client is the address the packets must come from; the first packet
	// fixes the port.
	client     netip.Addr
	clientAddr string
	clientKey  string
	inbound    string

	mu     sync.Mutex
	peer   netip.AddrPort
	flows  map[string]*udpFlow
	closed bool
}

// serveUDPAssociate serves a client's UDP ASSOCIATE until its TCP connection
// (conn, read through client) ends.
func (s *SOCKSServer) serveUDPAssociate(client io.Reader, conn net.Conn, clientAddr string) {
	opener, ok := s.upstream.(udpTunnelOpener)
	remote, remoteOK := addrOf(conn.RemoteAddr())
	local, localOK := addrOf(conn.LocalAddr())
	if !ok || !remoteOK || !localOK {
		s.Notices.record(NoticeCommand, "UDP", "")
		_ = writeSOCKSReply(conn, socksReplyCmdUnsup, nil)
		return
	}
	sock, err := net.ListenUDP("udp", &net.UDPAddr{IP: local.AsSlice()})
	if err != nil {
		logx.Warn("opening a UDP socket for a SOCKS5 client failed client=%s err=%s", clientAddr, logx.Err(err))
		_ = writeSOCKSReply(conn, socksReplyFailure, nil)
		return
	}
	defer sock.Close()
	if err := writeSOCKSReply(conn, socksReplySuccess, sock.LocalAddr()); err != nil {
		return
	}
	logx.Debug("SOCKS5 UDP ASSOCIATE client=%s relay=%s", clientAddr, sock.LocalAddr())
	a := &udpAssociation{
		s:          s,
		opener:     opener,
		sock:       sock,
		conn:       conn,
		client:     remote,
		clientAddr: clientAddr,
		clientKey:  clientAffinityKey(conn.RemoteAddr()),
		inbound:    s.inbound("socks5"),
		flows:      map[string]*udpFlow{},
	}
	defer a.close()
	go func() {
		// The association lasts as long as this connection.
		_, _ = io.Copy(io.Discard, client)
		_ = sock.Close()
	}()
	go a.closeIdle()
	a.readClient()
}

// addrOf is the IP address of a TCP address.
func addrOf(addr net.Addr) (netip.Addr, bool) {
	tcp, ok := addr.(*net.TCPAddr)
	if !ok {
		return netip.Addr{}, false
	}
	ip, ok := netip.AddrFromSlice(tcp.IP)
	return ip.Unmap(), ok
}

// readClient takes the client's packets until the socket closes.
func (a *udpAssociation) readClient() {
	buf := make([]byte, udpMaxPacket+1)
	for {
		n, from, err := a.sock.ReadFromUDPAddrPort(buf)
		if err != nil {
			if errors.Is(err, net.ErrClosed) {
				return
			}
			// On Windows an ICMP unreachable for an earlier reply surfaces
			// as a read error; the socket goes on.
			logx.Debug("SOCKS5 UDP read err=%s", logx.Err(err))
			if a.isClosed() {
				return
			}
			continue
		}
		from = netip.AddrPortFrom(from.Addr().Unmap(), from.Port())
		if from.Addr() != a.client {
			continue
		}
		target, payload, ok := parseUDPRequest(buf[:n])
		if !ok {
			continue
		}
		a.mu.Lock()
		if !a.peer.IsValid() {
			a.peer = from
		}
		sameClient := a.peer == from
		a.mu.Unlock()
		if !sameClient {
			continue
		}
		a.flow(target).send(payload)
	}
}

func (a *udpAssociation) isClosed() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.closed
}

// flow returns target's flow, making room for it when there are too many.
func (a *udpAssociation) flow(target string) *udpFlow {
	a.mu.Lock()
	defer a.mu.Unlock()
	if f, ok := a.flows[target]; ok {
		return f
	}
	if len(a.flows) >= udpMaxFlows {
		var oldest *udpFlow
		for _, f := range a.flows {
			if oldest == nil || f.lastUsed.Load() < oldest.lastUsed.Load() {
				oldest = f
			}
		}
		delete(a.flows, oldest.target)
		go oldest.close()
	}
	f := &udpFlow{a: a, target: target, header: udpReplyHeader(target)}
	f.lastUsed.Store(time.Now().UnixNano())
	a.flows[target] = f
	return f
}

// closeIdle closes the flows without packets, until the association ends.
func (a *udpAssociation) closeIdle() {
	ticker := time.NewTicker(udpFlowCheck)
	defer ticker.Stop()
	for range ticker.C {
		a.mu.Lock()
		if a.closed {
			a.mu.Unlock()
			return
		}
		for target, f := range a.flows {
			if time.Since(time.Unix(0, f.lastUsed.Load())) > udpFlowIdle {
				delete(a.flows, target)
				go f.close()
			}
		}
		a.mu.Unlock()
	}
}

func (a *udpAssociation) close() {
	a.mu.Lock()
	a.closed = true
	flows := a.flows
	a.flows = map[string]*udpFlow{}
	a.mu.Unlock()
	for _, f := range flows {
		f.close()
	}
	logx.Debug("SOCKS5 UDP association ended client=%s", a.clientAddr)
}
