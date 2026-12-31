package l3socks

import (
	"context"
	"net"
	"net/netip"
	"os"
	"sync"
	"time"

	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
)

const (
	socksVersion        = 5
	socksCmdConnect     = 1
	socksAuthNone       = 0
	socksAuthNoMatch    = 0xff
	socksAtypIPv4       = 1
	socksAtypDomain     = 3
	socksAtypIPv6       = 4
	socksRepSuccess     = 0
	socksRepFailure     = 1
	socksRepHostUnreach = 4
	socksRepCmdNotSupp  = 7
	socksRepAtypNotSupp = 8
	socksHandshakeLimit = 30 * time.Second
	socksLookupTimeout  = 12 * time.Second
	socksChannelSize    = 4096
)

type Config struct {
	IPv4        string
	IPv6        string
	MTU         int
	DNS         []string
	Listen      string
	DialTimeout time.Duration
	Logf        func(string, ...any)
}

type Server struct {
	cfg      Config
	file     *os.File
	stack    *stack.Stack
	ep       *channel.Endpoint
	resolver *resolver
	ln       net.Listener
	ctx      context.Context
	cancel   context.CancelFunc
	wg       sync.WaitGroup
	writeMu  sync.Mutex
	hasIPv4  bool
	hasIPv6  bool
}

func (s *Server) Port() int {
	if s.ln == nil {
		return 0
	}
	addr, ok := s.ln.Addr().(*net.TCPAddr)
	if !ok {
		return 0
	}
	return addr.Port
}

func (s *Server) Done() <-chan struct{} {
	return s.ctx.Done()
}

func (s *Server) Close() {
	s.cancel()
	_ = s.ln.Close()
	_ = s.file.Close()
	s.stack.Close()
	s.ep.Close()
	done := make(chan struct{})
	go func() {
		s.wg.Wait()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(500 * time.Millisecond):
	}
}

func (s *Server) acceptLoop() {
	defer s.wg.Done()
	for {
		conn, err := s.ln.Accept()
		if err != nil {
			if s.ctx.Err() != nil {
				return
			}
			if ne, ok := err.(net.Error); ok && ne.Temporary() {
				time.Sleep(20 * time.Millisecond)
				continue
			}
			s.cancel()
			return
		}
		s.wg.Add(1)
		go func(c net.Conn) {
			defer s.wg.Done()
			s.handle(c)
		}(conn)
	}
}

func (s *Server) handle(client net.Conn) {
	defer client.Close()
	_ = client.SetDeadline(time.Now().Add(socksHandshakeLimit))
	host, addr, port, ok := s.handshake(client)
	if !ok {
		return
	}
	if !addr.IsValid() {
		lookupCtx, cancel := context.WithTimeout(s.ctx, socksLookupTimeout)
		resolved, err := s.resolver.Lookup(lookupCtx, host)
		cancel()
		if err != nil {
			s.cfg.Logf("DNS %s: %v", host, err)
			_ = writeReply(client, socksRepHostUnreach)
			return
		}
		addr = resolved
	}
	if !s.familyAvailable(addr) {
		_ = writeReply(client, socksRepHostUnreach)
		return
	}
	dialCtx, cancel := context.WithTimeout(s.ctx, s.cfg.DialTimeout)
	remote, err := s.dial(dialCtx, addr, port)
	cancel()
	if err != nil {
		_ = writeReply(client, socksRepFailure)
		return
	}
	if err := writeReply(client, socksRepSuccess); err != nil {
		_ = remote.Close()
		return
	}
	_ = client.SetDeadline(time.Time{})
	_ = remote.SetDeadline(time.Time{})
	relay(client, remote)
	_ = remote.Close()
}

func (s *Server) familyAvailable(addr netip.Addr) bool {
	if addr.Is4() {
		return s.hasIPv4
	}
	if addr.Is6() {
		return s.hasIPv6
	}
	return false
}

func (s *Server) dial(ctx context.Context, addr netip.Addr, port uint16) (net.Conn, error) {
	return gonet.DialContextTCP(ctx, s.stack, fullAddr(addr, port), networkFor(addr))
}
