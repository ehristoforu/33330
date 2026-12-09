package tunnel

import (
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/wire"
)

func TestProbeBytesClamp(t *testing.T) {
	cases := []struct {
		in   []string
		want int64
	}{
		{[]string{"PROBE", "1", "down", "1024"}, 1024},
		{[]string{"PROBE", "1", "down", "0"}, 0},
		{[]string{"PROBE", "1", "down", "-5"}, 0},
		{[]string{"PROBE", "1", "down", "999999999"}, 0},
		{[]string{"PROBE", "1", "down"}, 0},
	}
	for _, c := range cases {
		if got := probeBytes(c.in); got != c.want {
			t.Fatalf("probeBytes(%v)=%d want %d", c.in, got, c.want)
		}
	}
}

func TestProbeBulkCountsPayload(t *testing.T) {
	c := NewClient(config.Profile{}, "dev")
	c.deliverProbe(wire.Frame{Type: wire.TypeProbe, Payload: []byte{0, 0, 0, 1, 1, 2, 3}})
	if got := c.probeDown.Load(); got != 3 {
		t.Fatalf("probeDown=%d want 3", got)
	}
}

func TestProbeControlRouted(t *testing.T) {
	c := NewClient(config.Profile{}, "dev")
	c.deliverProbe(wire.Frame{Type: wire.TypeControl, Payload: []byte("PROBEOK|1|ping|42")})
	select {
	case line := <-c.probeCh:
		if line != "PROBEOK|1|ping|42" {
			t.Fatalf("line=%q", line)
		}
	default:
		t.Fatal("probe control not delivered")
	}
}

func TestKeepAliveClamp(t *testing.T) {
	c := NewClient(config.Profile{}, "dev")
	c.SetKeepAlive(time.Second)
	if c.keepAlive != 5*time.Second {
		t.Fatalf("low clamp=%v", c.keepAlive)
	}
	c.SetKeepAlive(10 * time.Minute)
	if c.keepAlive != time.Minute {
		t.Fatalf("high clamp=%v", c.keepAlive)
	}
	c.SetKeepAlive(0)
	if c.keepAlive != 0 {
		t.Fatalf("zero must keep qWDTT random, got %v", c.keepAlive)
	}
}
