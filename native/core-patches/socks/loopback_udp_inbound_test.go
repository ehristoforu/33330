package socks

import (
	"bufio"
	"context"
	"errors"
	"io"
	"net"
	"sync"
	"testing"
	"time"

	"github.com/sagernet/sing/common/auth"
	"github.com/sagernet/sing/common/buf"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/protocol/socks/socks5"
)

type trackedInboundListener struct {
	mu     sync.Mutex
	packet *trackedUDPSocket
}

func (l *trackedInboundListener) ListenPacket(config net.ListenConfig, ctx context.Context, network, address string) (net.PacketConn, error) {
	packet, err := config.ListenPacket(ctx, network, address)
	if err != nil {
		return nil, err
	}
	l.mu.Lock()
	l.packet = &trackedUDPSocket{PacketConn: packet, reads: make(chan struct{}, 16)}
	l.mu.Unlock()
	return l.socket(), nil
}
func (l *trackedInboundListener) socket() *trackedUDPSocket {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.packet
}

type inboundEcho struct {
	tcp net.Conn
	err error
}

func (h *inboundEcho) NewConnectionEx(_ context.Context, conn net.Conn, _, _ M.Socksaddr, _ N.CloseHandlerFunc) {
	h.err = errors.New("unexpected TCP request")
	_ = conn.Close()
}
func (h *inboundEcho) NewPacketConnectionEx(_ context.Context, conn N.PacketConn, _, _ M.Socksaddr, _ N.CloseHandlerFunc) {
	defer conn.Close()
	packet := buf.NewPacket()
	destination, err := conn.ReadPacket(packet)
	if err != nil {
		packet.Release()
		h.err = err
		return
	}
	if string(packet.Bytes()) != "ping" {
		packet.Release()
		h.err = errors.New("inbound accepted an attacker as first UDP sender")
		return
	}
	reply := buf.NewPacket()
	reply.Resize(3+M.MaxSocksaddrLength, 0)
	_, _ = reply.Write(packet.Bytes())
	packet.Release()
	if err = conn.WritePacket(reply, destination); err != nil {
		h.err = err
		return
	}
	_, _ = io.Copy(io.Discard, h.tcp)
}

func TestAuthenticatedLoopbackInboundRejectsFirstPacketRaceAndKeepsUDP(t *testing.T) {
	listener := &trackedInboundListener{}
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		handler := &inboundEcho{tcp: tcp}
		err := HandleConnectionEx(context.Background(), tcp, bufio.NewReader(tcp),
			auth.NewAuthenticator([]auth.User{{Username: "session", Password: "secret"}}), handler, listener, 5*time.Second,
			M.SocksaddrFromNet(tcp.RemoteAddr()), nil)
		if err != nil {
			return err
		}
		return handler.err
	})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	client, err := NewClient(&sourceDialer{}, server, Version5, "session", "secret").DialContext(ctx, N.NetworkUDP, M.ParseSocksaddr("1.1.1.1:53"))
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	attacker, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer attacker.Close()
	// Valid SOCKS framing from the wrong source port must not win the first-packet race.
	if _, err = attacker.WriteTo([]byte{0, 0, 0, 1, 1, 1, 1, 1, 0, 53, 'e', 'v', 'i', 'l'}, listener.socket().LocalAddr()); err != nil {
		t.Fatal(err)
	}
	select {
	case <-listener.socket().reads:
	case <-time.After(3 * time.Second):
		t.Fatal("server did not consume forged packet")
	}
	_ = client.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err = client.Write([]byte("ping")); err != nil {
		t.Fatal(err)
	}
	response := make([]byte, 128)
	n, err := client.Read(response)
	if err != nil {
		t.Fatal(err)
	}
	if string(response[:n]) != "ping" {
		t.Fatalf("bad UDP echo %q", response[:n])
	}
	_ = client.Close()
	checkServer(t, done)
}

// A UDP source that is half declared (a port without an address of the peer) is still refused.
func TestAuthenticatedLoopbackInboundRejectsForeignUDPSource(t *testing.T) {
	listener := &trackedInboundListener{}
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		err := HandleConnectionEx(context.Background(), tcp, bufio.NewReader(tcp),
			auth.NewAuthenticator([]auth.User{{Username: "session", Password: "secret"}}), &inboundEcho{tcp: tcp}, listener, time.Second,
			M.SocksaddrFromNet(tcp.RemoteAddr()), nil)
		if err == nil {
			return errors.New("inbound accepted a UDP source of another host")
		}
		if listener.socket() != nil {
			return errors.New("inbound allocated UDP relay before source validation")
		}
		return nil
	})
	tcp, err := net.Dial("tcp", server.String())
	if err != nil {
		t.Fatal(err)
	}
	defer tcp.Close()
	_ = tcp.SetDeadline(time.Now().Add(5 * time.Second))
	// The source-bound handshake sends the address as given; the public one would send 0.0.0.0:0.
	if _, err = clientHandshake5(tcp, socks5.CommandUDPAssociate, M.ParseSocksaddr("1.1.1.1:53"), "session", "secret", true); err == nil {
		t.Fatal("a foreign UDP source unexpectedly accepted")
	}
	checkServer(t, done)
}

// Regression: an ordinary client with a password asks for UDP with 0.0.0.0:0, as the
// SOCKS5 RFC allows; the system proxy refused it and UDP did not work at all.
func TestAuthenticatedLoopbackInboundAcceptsUndeclaredUDPSource(t *testing.T) {
	listener := &trackedInboundListener{}
	server, done := localSOCKSTest(t, func(tcp net.Conn) error {
		return HandleConnectionEx(context.Background(), tcp, bufio.NewReader(tcp),
			auth.NewAuthenticator([]auth.User{{Username: "session", Password: "secret"}}), &inboundEcho{tcp: tcp}, listener, time.Second,
			M.SocksaddrFromNet(tcp.RemoteAddr()), nil)
	})
	tcp, err := net.Dial("tcp", server.String())
	if err != nil {
		t.Fatal(err)
	}
	_ = tcp.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err = ClientHandshake5(tcp, socks5.CommandUDPAssociate, M.ParseSocksaddr("0.0.0.0:0"), "session", "secret"); err != nil {
		t.Fatal("an undeclared UDP source was refused:", err)
	}
	if listener.socket() == nil {
		t.Fatal("no UDP relay for an undeclared source")
	}
	_ = tcp.Close()
	_ = done
}
