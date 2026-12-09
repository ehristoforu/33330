package tunnel

import (
	"context"
	"net"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
)

type nopChannel struct{}

func (n *nopChannel) Send(context.Context, []byte) error   { return nil }
func (n *nopChannel) Recv(context.Context) ([]byte, error) { return nil, context.Canceled }
func (n *nopChannel) Close() error                         { return nil }

func testServer() *Server {
	_, ipnet, _ := net.ParseCIDR("10.77.0.0/16")
	return NewServer(nil, nil, []string{"1.1.1.1"}, 1280, ipnet)
}

func TestRegisterRawReplacesWithoutDeadlock(t *testing.T) {
	s := testServer()
	ch := &nopChannel{}
	ip := net.ParseIP("10.77.0.2")
	first := s.registerRaw("peer", ch, "dev", "acc", ip)

	done := make(chan struct{})
	go func() {
		s.registerRaw("peer", ch, "dev", "acc", ip)
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("registerRaw deadlocked on session replacement")
	}
	second := s.sessionByKey("peer")
	if second == nil || second == first {
		t.Fatal("session must be replaced")
	}
	select {
	case <-first.closed:
	default:
		t.Fatal("old session must be stopped")
	}
}

func TestWaitProbeReportsServerError(t *testing.T) {
	c := &Client{probeCh: make(chan string, 1)}
	c.probeCh <- "PROBEERR|busy"
	line, ok := c.waitProbe(context.Background(), time.Second, "PROBEOK|1|ping|")
	if ok {
		t.Fatal("expected not ok")
	}
	if line != "PROBEERR|busy" {
		t.Fatalf("line=%q", line)
	}
}

var _ carrier.Channel = (*nopChannel)(nil)
