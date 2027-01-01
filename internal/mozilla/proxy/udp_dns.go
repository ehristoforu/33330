package proxy

import (
	"context"
	"net"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

const (
	// dnsUDPConcurrent bounds the DNS queries of one tunnel being answered.
	dnsUDPConcurrent = 8
	// dnsUDPTimeout bounds one query.
	dnsUDPTimeout = 10 * time.Second
)

// dnsUDPTunnel answers a client's DNS over UDP with DNS over HTTPS through
// Mozilla, which does not carry port 53.
type dnsUDPTunnel struct {
	exchange ExchangeFunc
	replies  chan []byte
	slots    chan struct{}
	ctx      context.Context
	cancel   context.CancelFunc
}

func newDNSUDPTunnel(exchange ExchangeFunc) *dnsUDPTunnel {
	ctx, cancel := context.WithCancel(context.Background())
	return &dnsUDPTunnel{
		exchange: exchange,
		replies:  make(chan []byte, dnsUDPConcurrent),
		slots:    make(chan struct{}, dnsUDPConcurrent),
		ctx:      ctx,
		cancel:   cancel,
	}
}

func (t *dnsUDPTunnel) ReadPacket(p []byte) (int, error) {
	select {
	case reply := <-t.replies:
		return copy(p, reply), nil
	case <-t.ctx.Done():
		return 0, net.ErrClosed
	}
}

func (t *dnsUDPTunnel) WritePacket(p []byte) error {
	if t.ctx.Err() != nil {
		return net.ErrClosed
	}
	select {
	case t.slots <- struct{}{}:
	default:
		return nil // too many at once: lost, like any UDP packet
	}
	query := append([]byte(nil), p...)
	go func() {
		defer func() { <-t.slots }()
		ctx, cancel := context.WithTimeout(t.ctx, dnsUDPTimeout)
		defer cancel()
		reply, err := t.exchange(ctx, query)
		if err != nil {
			logx.Debug("DNS over UDP through the proxy: %s", logx.Err(err))
			return
		}
		select {
		case t.replies <- reply:
		case <-t.ctx.Done():
		}
	}()
	return nil
}

func (t *dnsUDPTunnel) Close() error {
	t.cancel()
	return nil
}
