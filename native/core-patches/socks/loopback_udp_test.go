package socks

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"testing"
	"time"

	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/common/varbin"
	"github.com/sagernet/sing/protocol/socks/socks5"
)

func TestLoopbackUDPAdvertisesBoundSourceAndRejectsInjectedReplies(t *testing.T) {
	dialer := &sourceDialer{}
	relay, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer relay.Close()
	attacker, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer attacker.Close()
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		request, err := socksTestAuth(tcp)
		if err != nil {
			return err
		}
		packet := dialer.socket()
		if packet == nil {
			return errors.New("UDP source was not bound before handshake")
		}
		want := M.SocksaddrFromNet(packet.LocalAddr()).Unwrap()
		if request.Command != socks5.CommandUDPAssociate || request.Destination != want || want.Port == 0 {
			return fmt.Errorf("wrong advertised UDP source: got %v, want %v", request.Destination, want)
		}
		if err = socks5.WriteResponse(tcp, socks5.Response{ReplyCode: socks5.ReplyCodeSuccess, Bind: M.SocksaddrFromNet(relay.LocalAddr())}); err != nil {
			return err
		}
		_ = relay.SetDeadline(time.Now().Add(5 * time.Second))
		buffer := make([]byte, 4096)
		n, source, err := relay.ReadFromUDP(buffer)
		if err != nil {
			return err
		}
		if M.SocksaddrFromNet(source).Unwrap() != want {
			return errors.New("UDP source changed after authentication")
		}
		forged := append([]byte(nil), buffer[:n]...)
		copy(forged[len(forged)-4:], "evil")
		if _, err = attacker.WriteToUDP(forged, source); err != nil {
			return err
		}
		// Ensure the forged datagram was actually read before delivering the valid reply.
		select {
		case <-packet.reads:
		case <-time.After(3 * time.Second):
			return errors.New("forged packet was not consumed")
		}
		if _, err = relay.WriteToUDP(buffer[:n], source); err != nil {
			return err
		}
		_, _ = io.Copy(io.Discard, tcp)
		return nil
	})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	client := NewClient(dialer, server, Version5, "session", "secret")
	conn, err := client.DialContext(ctx, N.NetworkUDP, M.ParseSocksaddr("1.1.1.1:53"))
	if err != nil {
		t.Fatal(err)
	}
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err = conn.Write([]byte("ping")); err != nil {
		t.Fatal(err)
	}
	buffer := make([]byte, 4096)
	n, err := conn.Read(buffer)
	if err != nil {
		t.Fatal(err)
	}
	if string(buffer[:n]) != "ping" {
		t.Fatalf("accepted unauthenticated relay packet: %q", buffer[:n])
	}
	_ = conn.Close()
	if !dialer.socket().closed.Load() {
		t.Fatal("association close leaked UDP socket")
	}
	checkServer(t, done)
}

func TestLoopbackUDPHandshakeCancellationClosesPreboundSocket(t *testing.T) {
	dialer := &sourceDialer{}
	authSeen := make(chan struct{})
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		if _, err := socks5.ReadAuthRequest(varbin.StubReader(tcp)); err != nil {
			return err
		}
		close(authSeen)
		_, _ = io.Copy(io.Discard, tcp)
		return nil
	})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	result := make(chan error, 1)
	go func() {
		conn, err := NewClient(dialer, server, Version5, "session", "secret").DialContext(ctx, N.NetworkUDP, M.ParseSocksaddr("1.1.1.1:53"))
		if conn != nil {
			_ = conn.Close()
		}
		result <- err
	}()
	select {
	case <-authSeen:
	case <-time.After(5 * time.Second):
		t.Fatal("handshake did not start")
	}
	cancel()
	select {
	case err := <-result:
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("cancellation returned %v", err)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("cancellation left handshake blocked")
	}
	if dialer.socket() == nil || !dialer.socket().closed.Load() {
		t.Fatal("cancellation leaked prebound UDP socket")
	}
	checkServer(t, done)
}

func TestLoopbackUDPRejectsUnauthenticatedServerDowngrade(t *testing.T) {
	dialer := &sourceDialer{}
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		if _, err := socks5.ReadAuthRequest(varbin.StubReader(tcp)); err != nil {
			return err
		}
		return socks5.WriteAuthResponse(tcp, socks5.AuthResponse{Method: socks5.AuthTypeNotRequired})
	})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := NewClient(dialer, server, Version5, "session", "secret").DialContext(ctx, N.NetworkUDP, M.ParseSocksaddr("1.1.1.1:53"))
	if conn != nil {
		_ = conn.Close()
	}
	if err == nil {
		t.Fatal("accepted authentication downgrade")
	}
	if dialer.socket() == nil || !dialer.socket().closed.Load() {
		t.Fatal("failed authentication leaked UDP socket")
	}
	checkServer(t, done)
}

func TestRemoteSOCKSHandshakeKeepsNATCompatibleUnknownUDPSource(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	done := make(chan error, 1)
	go func() {
		defer server.Close()
		reader := varbin.StubReader(server)
		if _, err := socks5.ReadAuthRequest(reader); err != nil {
			done <- err
			return
		}
		if err := socks5.WriteAuthResponse(server, socks5.AuthResponse{Method: socks5.AuthTypeNotRequired}); err != nil {
			done <- err
			return
		}
		request, err := socks5.ReadRequest(reader)
		if err != nil {
			done <- err
			return
		}
		if request.Destination.Port != 0 {
			done <- errors.New("remote client advertised a private NAT source port")
			return
		}
		done <- socks5.WriteResponse(server, socks5.Response{ReplyCode: socks5.ReplyCodeSuccess, Bind: M.ParseSocksaddr("192.0.2.1:5000")})
	}()
	_ = client.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err := ClientHandshake5(client, socks5.CommandUDPAssociate, M.ParseSocksaddr("1.1.1.1:53"), "", ""); err != nil {
		t.Fatal(err)
	}
	checkServer(t, done)
}
