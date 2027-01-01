package proxy

import (
	"bufio"
	"errors"
	"fmt"
	"net"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

const (
	socksVersion5       = 0x05
	socksCmdConnect     = 0x01
	socksAtypIPv4       = 0x01
	socksAtypDomain     = 0x03
	socksAtypIPv6       = 0x04
	socksAuthNoAuth     = 0x00
	socksAuthUserPass   = 0x02
	socksUserPassVer    = 0x01
	socksAuthNoAccept   = 0xff
	socksReplySuccess   = 0x00
	socksReplyFailure   = 0x01
	socksReplyNotAllow  = 0x02
	socksReplyNetUnrch  = 0x03
	socksReplyHostUnrch = 0x04
	socksReplyCmdUnsup  = 0x07
	socksReplyAtypUnsup = 0x08
)

type SOCKSServer struct {
	// Auth, when set, requires username/password authentication.
	Auth *socksCredentials
	// Notices, when set, collects requests refused because of a limit, for
	// the dashboard.
	Notices *Notices
	// Allow, when set, refuses at once a target (host, port) it rejects,
	// without trying it: the TUN mode's rule for the ports Guardian proxy
	// does not carry.
	Allow func(host, port string) bool
	// AllowUDP, when set, does the same for UDP: a destination it rejects gets
	// no tunnel, and its packets are dropped.
	AllowUDP func(host, port string) bool
	// Conns, when set, lists the connections (the dashboard's Connections),
	// as Inbound: "tun", or by the client's protocol (socks5, http) when
	// empty. Transport tells h2 or h3 for a connection through Guardian.
	Conns            *Connections
	Inbound          string
	Transport        func() string
	upstream         tunnelOpener
	handshakeTimeout time.Duration
	idleTimeout      time.Duration
	connSlots        chan struct{}
	// failures collapses the identical warnings one outage produces, so the
	// log shows the reason once with a count instead of once per connection.
	failures repeatedFailures
	// rejections does the same for clients refused at the connection limit:
	// a browser whose connections pile up on a stalled session retries in a
	// burst, hundreds within a second.
	rejections repeatedFailures
}

func NewSOCKSServer(upstream tunnelOpener, handshakeTimeout, idleTimeout time.Duration, maxConns int) *SOCKSServer {
	var slots chan struct{}
	if maxConns > 0 {
		slots = make(chan struct{}, maxConns)
	}
	return &SOCKSServer{
		upstream:         upstream,
		handshakeTimeout: handshakeTimeout,
		idleTimeout:      idleTimeout,
		connSlots:        slots,
	}
}

func (s *SOCKSServer) acquireConnSlot() bool {
	if s.connSlots == nil {
		return true
	}
	select {
	case s.connSlots <- struct{}{}:
		return true
	default:
		return false
	}
}

func (s *SOCKSServer) releaseConnSlot() {
	if s.connSlots == nil {
		return
	}
	<-s.connSlots
}

// rejectionQuiet is how long without a refusal at the connection limit
// ends the burst of refusals.
const rejectionQuiet = 10 * time.Second

func (s *SOCKSServer) handleConn(conn net.Conn) {
	start := time.Now()
	clientAddr := logx.Addr(conn.RemoteAddr())
	if !s.acquireConnSlot() {
		logx.Debug("client rejected: connection limit reached client=%s", clientAddr)
		if log, held := s.rejections.note("connection limit reached"); log {
			more := ""
			if held > 0 {
				more = fmt.Sprintf(" (and %d more clients were refused before)", held)
			}
			logx.Warn("client rejected: connection limit reached limit=%d client=%s%s", cap(s.connSlots), clientAddr, more)
		}
		_ = conn.Close()
		return
	}
	// A client getting in once refusals have stopped closes the account for
	// the burst; at the limit, clients get in between refusals all the time,
	// and each would start a new warning.
	if _, held := s.rejections.settledQuiet(rejectionQuiet); held > 0 {
		logx.Info("clients are accepted again; %d more were refused at the connection limit", held)
	}
	defer s.releaseConnSlot()
	defer conn.Close()
	logx.Debug("client connected client=%s", clientAddr)

	if s.handshakeTimeout > 0 {
		_ = conn.SetDeadline(time.Now().Add(s.handshakeTimeout))
	}
	// SOCKS5 starts with its version byte; anything else is an HTTP proxy
	// request on the same port.
	reader := bufio.NewReader(conn)
	first, err := reader.Peek(1)
	if err != nil {
		return
	}
	client := &bufferedConn{Conn: conn, r: reader}
	if first[0] != socksVersion5 {
		s.serveHTTP(client, clientAddr, start)
		return
	}
	command, target, replyCode, err := handshakeSOCKS5Request(client, s.Auth)
	if err == nil && command == socksCmdUDP {
		if s.handshakeTimeout > 0 {
			_ = conn.SetDeadline(time.Time{})
		}
		s.serveUDPAssociate(client, conn, clientAddr)
		return
	}
	if err != nil {
		var cmdErr *unsupportedCommandError
		switch {
		case errors.Is(err, errSOCKSAuth):
			logx.Warn("SOCKS5 client rejected: %s client=%s", err, clientAddr)
		case errors.As(err, &cmdErr):
			s.Notices.record(NoticeCommand, cmdErr.name(), "")
			logx.Warn("SOCKS5 client asked for %s, which this proxy does not support client=%s", cmdErr.name(), clientAddr)
		default:
			logx.Debug("SOCKS5 handshake failed client=%s reply=%d err=%v", clientAddr, replyCode, err)
		}
		if replyCode != 0 {
			if writeErr := writeSOCKSReply(conn, replyCode, nil); writeErr != nil {
				logx.Debug("SOCKS5 handshake failure reply failed client=%s reply=%d err=%v", clientAddr, replyCode, writeErr)
			}
		}
		return
	}
	if s.handshakeTimeout > 0 {
		_ = conn.SetDeadline(time.Time{})
	}
	logx.Debug("SOCKS5 CONNECT requested client=%s target=%s", clientAddr, logx.Target(target))
	if s.Allow != nil {
		if host, port, err := net.SplitHostPort(target); err != nil || !s.Allow(host, port) {
			logx.Debug("SOCKS5 CONNECT refused at once: the VPN does not carry it client=%s target=%s", clientAddr, logx.Target(target))
			s.Conns.refused(s.inbound("socks5"), clientAddr, target, RoutePort)
			_ = writeSOCKSReply(conn, socksReplyNotAllow, nil)
			return
		}
	}

	upstreamConn, err := s.openTarget(conn, target, clientAddr, s.inbound("socks5"))
	if err != nil {
		reply := mapUpstreamError(err)
		if portRefused(target, err) {
			reply = socksReplyNotAllow
		}
		if writeErr := writeSOCKSReply(conn, reply, nil); writeErr != nil {
			logx.Debug("SOCKS5 upstream failure reply failed client=%s target=%s reply=%d err=%v", clientAddr, logx.Target(target), reply, writeErr)
		}
		return
	}
	defer upstreamConn.Close()

	if err := writeSOCKSReply(conn, socksReplySuccess, conn.LocalAddr()); err != nil {
		logx.Debug("SOCKS5 success reply failed client=%s target=%s err=%v", clientAddr, logx.Target(target), err)
		return
	}

	proxyBidirectional(client, upstreamConn, s.idleTimeout)
	logx.Debug("client disconnected client=%s target=%s duration=%s", clientAddr, logx.Target(target), time.Since(start).Round(time.Millisecond))
}

// inbound is how a client came, for the list of connections: the server's
// Inbound, else protocol.
func (s *SOCKSServer) inbound(protocol string) string {
	if s.Inbound != "" {
		return s.Inbound
	}
	return protocol
}

func clientAffinityKey(addr net.Addr) string {
	if addr == nil {
		return ""
	}
	if tcpAddr, ok := addr.(*net.TCPAddr); ok && tcpAddr.IP != nil {
		return tcpAddr.IP.String()
	}
	if host, _, err := net.SplitHostPort(addr.String()); err == nil {
		return host
	}
	return addr.String()
}
