package daemon

import (
	"context"
	"errors"
	"net"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/egress"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

const signInProxyDialTimeout = 20 * time.Second

type directTunnelOpener struct{ timeout time.Duration }

func (o directTunnelOpener) OpenTunnel(authority string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), o.timeout)
	defer cancel()
	if egress.OwnDial(authority) {
		return nil, errors.New("refusing to proxy the proxy's own connection")
	}
	return resolver.Dial(ctx, "tcp", authority)
}

type signInProxyServer struct {
	ln   net.Listener
	addr string
}

func startSignInProxy() (*signInProxyServer, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	opener := directTunnelOpener{timeout: signInProxyDialTimeout}
	socks := proxy.NewSOCKSServer(opener, config.HandshakeTimeout, config.IdleTimeout, 64)
	socks.Notices = &proxy.Notices{}
	socks.Conns = &proxy.Connections{}
	socks.Inbound = "signin"
	go proxy.ServeSOCKS(ln, socks)
	addr := ln.Addr().String()
	logx.Info("sign-in proxy listening on %s", addr)
	return &signInProxyServer{ln: ln, addr: addr}, nil
}

func (s *signInProxyServer) Close() {
	if s != nil && s.ln != nil {
		_ = s.ln.Close()
	}
}
