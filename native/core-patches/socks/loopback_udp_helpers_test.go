package socks

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/common/varbin"
	"github.com/sagernet/sing/protocol/socks/socks5"
)

type trackedUDPSocket struct {
	net.PacketConn
	closed atomic.Bool
	reads  chan struct{}
}

func (c *trackedUDPSocket) Close() error { c.closed.Store(true); return c.PacketConn.Close() }
func (c *trackedUDPSocket) ReadFrom(b []byte) (int, net.Addr, error) {
	n, source, err := c.PacketConn.ReadFrom(b)
	if err == nil {
		select {
		case c.reads <- struct{}{}:
		default:
		}
	}
	return n, source, err
}

type sourceDialer struct {
	mu     sync.Mutex
	packet *trackedUDPSocket
}

func (d *sourceDialer) DialContext(ctx context.Context, network string, address M.Socksaddr) (net.Conn, error) {
	if network != N.NetworkTCP {
		return nil, errors.New("UDP must be prebound, never dialed after handshake")
	}
	return (&net.Dialer{}).DialContext(ctx, network, address.String())
}
func (d *sourceDialer) ListenPacket(ctx context.Context, _ M.Socksaddr) (net.PacketConn, error) {
	packet, err := (&net.ListenConfig{}).ListenPacket(ctx, "udp4", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	d.mu.Lock()
	d.packet = &trackedUDPSocket{PacketConn: packet, reads: make(chan struct{}, 16)}
	d.mu.Unlock()
	return d.socket(), nil
}
func (d *sourceDialer) socket() *trackedUDPSocket { d.mu.Lock(); defer d.mu.Unlock(); return d.packet }

func socksTestAuth(conn net.Conn) (socks5.Request, error) {
	reader := varbin.StubReader(conn)
	auth, err := socks5.ReadAuthRequest(reader)
	if err != nil {
		return socks5.Request{}, err
	}
	if len(auth.Methods) != 1 || auth.Methods[0] != socks5.AuthTypeUsernamePassword {
		return socks5.Request{}, fmt.Errorf("authentication not offered: %v", auth.Methods)
	}
	if err = socks5.WriteAuthResponse(conn, socks5.AuthResponse{Method: socks5.AuthTypeUsernamePassword}); err != nil {
		return socks5.Request{}, err
	}
	password, err := socks5.ReadUsernamePasswordAuthRequest(reader)
	if err != nil {
		return socks5.Request{}, err
	}
	if password.Username != "session" || password.Password != "secret" {
		return socks5.Request{}, errors.New("wrong session credentials")
	}
	if err = socks5.WriteUsernamePasswordAuthResponse(conn, socks5.UsernamePasswordAuthResponse{Status: socks5.UsernamePasswordStatusSuccess}); err != nil {
		return socks5.Request{}, err
	}
	return socks5.ReadRequest(reader)
}

func localSOCKSTest(t *testing.T, handler func(net.Conn) error) (M.Socksaddr, <-chan error) {
	t.Helper()
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = listener.Close() })
	done := make(chan error, 1)
	go func() {
		conn, err := listener.Accept()
		if err != nil {
			done <- err
			return
		}
		defer conn.Close()
		_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
		done <- handler(conn)
	}()
	return M.SocksaddrFromNet(listener.Addr()).Unwrap(), done
}

func checkServer(t *testing.T, done <-chan error) {
	t.Helper()
	select {
	case err := <-done:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(6 * time.Second):
		t.Fatal("SOCKS test server did not finish")
	}
}
