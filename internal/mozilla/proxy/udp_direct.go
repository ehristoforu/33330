package proxy

import (
	"context"
	"errors"
	"net"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/routing"
)

// connUDPTunnel is a connected UDP socket: a route sending UDP directly.
type connUDPTunnel struct{ net.Conn }

// An ICMP unreachable for an earlier packet shows up as an error on the next
// read or write: it says nothing about the socket, which goes on until Close.
func (t connUDPTunnel) ReadPacket(p []byte) (int, error) {
	for {
		n, err := t.Conn.Read(p)
		if err == nil || errors.Is(err, net.ErrClosed) {
			return n, err
		}
		logx.Debug("reading UDP sent directly err=%s", logx.Err(err))
		time.Sleep(udpSocketErrorPause)
	}
}

func (t connUDPTunnel) WritePacket(p []byte) error {
	_, err := t.Conn.Write(p)
	if errors.Is(err, net.ErrClosed) {
		return err
	}
	return nil
}

// countedUDPTunnel counts a tunnel's packets and says its route.
type countedUDPTunnel struct {
	UDPTunnel
	up, down *atomic.Int64
	route    string
}

// Route is the route the tunnel took.
func (t countedUDPTunnel) Route() string { return t.route }

func (t countedUDPTunnel) ReadPacket(p []byte) (int, error) {
	n, err := t.UDPTunnel.ReadPacket(p)
	t.down.Add(int64(n))
	return n, err
}

func (t countedUDPTunnel) WritePacket(p []byte) error {
	t.up.Add(int64(len(p)))
	return t.UDPTunnel.WritePacket(p)
}

// OpenUDP routes a client's UDP as OpenTunnelForClient routes its TCP:
// directly or not at all by the rules; DNS answered here (Mozilla does not
// carry port 53); otherwise through Guardian, on the ports it carries, and
// through WARP while it carries the connections (SetWarpUDP).
func (o *RoutedOpener) OpenUDP(authority, clientKey string) (UDPTunnel, error) {
	if o.closed.Load() {
		return nil, errUDPEngineStopped
	}
	host, port, err := net.SplitHostPort(authority)
	if err != nil {
		return nil, err
	}
	decision := o.decide(host).Action
	switch decision {
	case routing.Direct:
		o.direct.Add(1)
		logx.Debug("route direct target=%s udp", logx.Target(authority))
		ctx, cancel := context.WithTimeout(context.Background(), directDialTimeout)
		defer cancel()
		dial := o.dial
		if remoteClient(clientKey) && o.dialRemote != nil {
			dial = o.dialRemote
		}
		conn, err := dial(ctx, "udp", authority)
		if err != nil {
			if errors.Is(err, ErrThisMachine) {
				o.direct.Add(-1)
				o.blocked.Add(1)
			}
			return nil, err
		}
		return countedUDPTunnel{UDPTunnel: connUDPTunnel{conn}, up: &o.meter.directUp, down: &o.meter.directDown, route: RouteDirect}, nil
	case routing.Block:
		o.blocked.Add(1)
		logx.Debug("route blocked target=%s udp", logx.Target(authority))
		return nil, ErrBlockedByRule
	}
	o.proxied.Add(1)
	if port == DNSPort && o.exchange != nil {
		return countedUDPTunnel{UDPTunnel: newDNSUDPTunnel(o.exchange), up: &o.meter.up, down: &o.meter.down, route: RouteVPN}, nil
	}
	// Through WARP while it carries the connections: what the WARP rules
	// match, what Guardian does not carry (calls of Telegram, WhatsApp, and
	// the like use other ports), or everything when WARP alone is used and
	// there is no Mozilla.
	if open := warpUDP.Load(); open != nil && (warpUDPAll.Load() ||
		decision == routing.Warp ||
		(!warpOtherPortsOff.Load() && !UDPPortAllowed(port))) {
		ctx, cancel := context.WithTimeout(context.Background(), warpTunnelTimeout)
		defer cancel()
		tunnel, err := (*open)(ctx, authority)
		if err != nil {
			return nil, &WarpError{err}
		}
		logx.Debug("route WARP target=%s udp", logx.Target(authority))
		return countedUDPTunnel{UDPTunnel: tunnel, up: &o.meter.up, down: &o.meter.down, route: RouteWarp}, nil
	}
	if !UDPPortAllowed(port) {
		return nil, ErrUDPPort
	}
	opener, ok := o.upstream.(udpTunnelOpener)
	if !ok {
		return nil, ErrUDPPort
	}
	tunnel, err := opener.OpenUDP(authority, clientKey)
	if err != nil {
		return nil, err
	}
	return countedUDPTunnel{UDPTunnel: tunnel, up: &o.meter.up, down: &o.meter.down, route: RouteVPN}, nil
}
