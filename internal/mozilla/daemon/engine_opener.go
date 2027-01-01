package daemon

import (
	"context"
	"net"
	"sync"

	"github.com/framecraft/framecraft/internal/mozilla/proxy"
)

type engineOpener struct{ e *engine }

func (o *engineOpener) OpenTunnel(authority string) (net.Conn, error) {
	return o.OpenTunnelForClient(authority, "")
}

func (o *engineOpener) OpenTunnelForClient(authority, clientKey string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), proxy.PassRenewTimeout)
	defer cancel()
	c, release, err := o.e.use(ctx)
	if err != nil {
		return nil, err
	}
	var conn net.Conn
	if clientKey != "" {
		conn, err = c.OpenTunnelForClient(authority, clientKey)
	} else {
		conn, err = c.OpenTunnel(authority)
	}
	if err != nil {
		release()
		return nil, err
	}
	return wrapReleasingConn(conn, release), nil
}

func (o *engineOpener) OpenUDP(authority, clientKey string) (proxy.UDPTunnel, error) {
	ctx, cancel := context.WithTimeout(context.Background(), proxy.PassRenewTimeout)
	defer cancel()
	c, release, err := o.e.use(ctx)
	if err != nil {
		return nil, err
	}
	tunnel, err := c.OpenUDP(authority, clientKey)
	if err != nil {
		release()
		return nil, err
	}
	return &releasingUDPTunnel{UDPTunnel: tunnel, release: release}, nil
}

type releasingConn struct {
	net.Conn
	release func()
	once    sync.Once
}

func (c *releasingConn) Close() error {
	err := c.Conn.Close()
	c.once.Do(c.release)
	return err
}

type halfClosingReleasingConn struct{ *releasingConn }

func (c halfClosingReleasingConn) CloseWrite() error {
	return c.Conn.(interface{ CloseWrite() error }).CloseWrite()
}

func wrapReleasingConn(conn net.Conn, release func()) net.Conn {
	r := &releasingConn{Conn: conn, release: release}
	if _, ok := conn.(interface{ CloseWrite() error }); ok {
		return halfClosingReleasingConn{r}
	}
	return r
}

type releasingUDPTunnel struct {
	proxy.UDPTunnel
	release func()
	once    sync.Once
}

func (t *releasingUDPTunnel) Close() error {
	err := t.UDPTunnel.Close()
	t.once.Do(t.release)
	return err
}
