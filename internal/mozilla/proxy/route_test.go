package proxy

import (
	"context"
	"net"
	"testing"
)

func TestSystemDOTGoesDirect(t *testing.T) {
	o := NewRoutedOpener(nil)
	defer o.Close()
	client, server := net.Pipe()
	defer server.Close()
	dialed := make(chan string, 1)
	o.dial = func(_ context.Context, network, address string) (net.Conn, error) {
		dialed <- network + " " + address
		return client, nil
	}
	conn, err := o.OpenTunnelForClient("dns.example:853", "127.0.0.1")
	if err != nil {
		t.Fatalf("OpenTunnelForClient: %v", err)
	}
	defer conn.Close()
	if got := <-dialed; got != "tcp dns.example:853" {
		t.Fatalf("dialed %q, want tcp dns.example:853", got)
	}
	if got := o.Counts().Direct; got != 1 {
		t.Fatalf("direct count = %d, want 1", got)
	}
}
