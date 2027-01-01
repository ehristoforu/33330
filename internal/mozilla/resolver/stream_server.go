package resolver

import (
	"context"
	"crypto/tls"
	"net"
	"net/netip"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/egress"
)

// streamServer queries a DoT, TCP, or UDP server through Go's resolver,
// which handles truncation, retries, and the wire format.
type streamServer struct {
	kind, host, port string
	r                *net.Resolver
}

func newStreamServer(kind, host, port string) *streamServer {
	s := &streamServer{kind: kind, host: host, port: port}
	s.r = &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
		// Go's resolver retries over TCP for a truncated UDP answer.
		if kind == "udp" && !strings.HasPrefix(network, "tcp") {
			return s.dial(ctx, "udp")
		}
		return s.dial(ctx, "tcp")
	}}
	return s
}

// dial connects to the server over UDP, or over a stream: TCP, or TLS for
// DNS over TLS.
func (s *streamServer) dial(ctx context.Context, network string) (net.Conn, error) {
	d := egress.Dialer(0)
	addr := net.JoinHostPort(s.host, s.port)
	if network == "udp" {
		return d.DialContext(ctx, "udp", addr)
	}
	raw, err := d.DialContext(ctx, "tcp", addr)
	if err != nil || s.kind != "tls" {
		return raw, err
	}
	// A TLS connection is a stream, so Go's resolver uses TCP framing on
	// it, which is what DNS over TLS expects.
	conn := tls.Client(raw, &tls.Config{ServerName: s.host, MinVersion: tls.VersionTLS12})
	if err := conn.HandshakeContext(ctx); err != nil {
		_ = raw.Close()
		return nil, err
	}
	return conn, nil
}

func (s *streamServer) lookup(ctx context.Context, host string) ([]netip.Addr, time.Duration, error) {
	addrs, err := s.r.LookupNetIP(ctx, "ip", host)
	for i := range addrs {
		addrs[i] = addrs[i].Unmap()
	}
	return addrs, 0, err
}

func (s *streamServer) lookup6(ctx context.Context, host string) ([]netip.Addr, time.Duration, error) {
	addrs, err := s.r.LookupNetIP(ctx, "ip6", host)
	return addrs, 0, err
}

func (s *streamServer) String() string {
	if s.kind == "udp" && s.port == "53" {
		return s.host
	}
	return s.kind + "://" + net.JoinHostPort(s.host, s.port)
}
