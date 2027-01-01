package proxy

import (
	"context"
	"errors"
	"strconv"
	"sync/atomic"
	"time"
)

// UDP through Guardian: a UDPTunnel carries one client socket's packets to one
// destination and back, over CONNECT-UDP (udp_h2.go). The Controller opens
// them on HTTP/2 connections of their own; RoutedOpener applies the routing
// rules and the ports; SOCKSServer serves them to clients (socks_udp.go).

// UDPTunnel is packets to one destination and its replies.
type UDPTunnel interface {
	// ReadPacket returns the next packet from the destination; an error ends
	// the tunnel.
	ReadPacket(p []byte) (int, error)
	// WritePacket sends p, which it does not keep. It does not wait; a packet
	// that cannot go now is dropped. An error ends the tunnel.
	WritePacket(p []byte) error
	Close() error
}

// udpTunnelOpener opens UDP tunnels to an authority (host:port) for the
// client with clientKey ("" for the core's own).
type udpTunnelOpener interface {
	OpenUDP(authority, clientKey string) (UDPTunnel, error)
}

// ErrUDPPort is UDP to a port Guardian proxy refuses, refused here without
// asking it.
var ErrUDPPort = errors.New("Guardian proxy does not carry UDP to this port")

// PortRange is a range of ports, both ends included.
type PortRange struct{ From, To uint16 }

// udpPorts are the UDP destination ports Guardian proxy connects to (measured
// 2026-10-30 through the tunnel; others answer 502 with Proxy-Status
// destination_ip_prohibited: 53, 123, 500, 1194, 3479-3481, 4500, 5349, 8000,
// 8801, 10000, 19132, 19302, 27015, 1024-49151, 65535).
var udpPorts = []PortRange{
	{80, 80}, {443, 443}, {3478, 3478}, {8080, 8080}, {8443, 8443}, {49152, 65534},
}

// warpUDP opens UDP to an authority through WARP while WARP carries the
// connections (SetWarpUDP); nil otherwise. warpUDPAll sends all UDP there,
// when WARP alone is used; otherwise only what Guardian does not carry.
var (
	warpUDP    atomic.Pointer[func(ctx context.Context, authority string) (UDPTunnel, error)]
	warpUDPAll atomic.Bool
)

// SetWarpUDP sets how UDP goes through WARP, and whether all of it does
// (all) or only to the ports Guardian does not carry; nil while WARP does not
// carry the connections.
func SetWarpUDP(open func(ctx context.Context, authority string) (UDPTunnel, error), all bool) {
	warpUDPAll.Store(all)
	if open == nil {
		warpUDP.Store(nil)
		return
	}
	warpUDP.Store(&open)
}

// warpOtherPortsOff keeps the connections to the ports Mozilla does not
// connect to from going through WARP while it carries the connections
// (routing.warp_other_ports off); they do not go out then.
var warpOtherPortsOff atomic.Bool

// SetWarpOtherPorts sets whether the TCP and the UDP to the ports Mozilla
// does not connect to go through WARP while it carries the connections
// (calls, games, mail, SSH); they do until set.
func SetWarpOtherPorts(on bool) { warpOtherPortsOff.Store(!on) }

// WarpCarriesUDP reports whether UDP to any port goes out now: through
// WARP, while it carries the connections (SetWarpUDP), when all of it goes
// there or that to the ports Guardian does not carry.
func WarpCarriesUDP() bool {
	return warpUDP.Load() != nil && (warpUDPAll.Load() || !warpOtherPortsOff.Load())
}

// WarpCarriesRuleUDP reports whether the UDP the WARP rules match goes
// through WARP now, to any port.
func WarpCarriesRuleUDP() bool {
	return warpUDP.Load() != nil
}

// UDPPorts lists the UDP ports Guardian proxy carries.
func UDPPorts() []PortRange { return append([]PortRange(nil), udpPorts...) }

// UDPPortAllowed reports whether Guardian proxy carries UDP to port.
func UDPPortAllowed(port string) bool {
	n, err := strconv.ParseUint(port, 10, 16)
	if err != nil {
		return false
	}
	for _, r := range udpPorts {
		if uint16(n) >= r.From && uint16(n) <= r.To {
			return true
		}
	}
	return false
}

const (
	// udpOpenRetries is how many times a failed open is tried again.
	udpOpenRetries = 2
	// udpMaxConns bounds the UDP connections to the proxy.
	udpMaxConns = 8
	// udpSocketErrorPause spaces the reads of a socket reporting errors.
	udpSocketErrorPause = 10 * time.Millisecond
)

var (
	// errUDPBusy is every UDP connection's streams in use.
	errUDPBusy = errors.New("every upstream UDP stream is in use")
	// errUDPEngineStopped ends a client's association: TCP tunnels end with
	// their connections, but an association would otherwise keep asking the
	// stopped engine for as long as its client sends.
	errUDPEngineStopped = errors.New("the proxy engine stopped")
)
