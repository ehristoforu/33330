package proxy

import (
	"context"
	"errors"
	"net"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/routing"
)

// OpenTunnelForClient keeps the client affinity of the upstream pool.
func (o *RoutedOpener) OpenTunnelForClient(authority, clientKey string) (net.Conn, error) {
	if _, port, err := net.SplitHostPort(authority); err == nil && port == SystemDNSPort {
		return o.openSystemDNS(authority, clientKey)
	}
	// A rule of the Proxy list keeps a connection on Mozilla: Google's
	// push server too, which otherwise goes directly first.
	pinned := false
	if host, _, err := net.SplitHostPort(authority); err == nil {
		decision := o.decide(host)
		pinned = decision.Action == routing.Proxy && decision.Rule != ""
		switch decision.Action {
		case routing.Direct:
			o.direct.Add(1)
			logx.Debug("route direct target=%s", logx.Target(authority))
			ctx, cancel := context.WithTimeout(context.Background(), directDialTimeout)
			defer cancel()
			dial := o.dial
			if remoteClient(clientKey) && o.dialRemote != nil {
				dial = o.dialRemote
			}
			conn, err := dial(ctx, "tcp", authority)
			if errors.Is(err, ErrThisMachine) {
				o.direct.Add(-1)
				o.blocked.Add(1)
				logx.Debug("route blocked: this machine itself target=%s", logx.Target(authority))
			}
			if err != nil {
				return nil, err
			}
			return countRouted(conn, &o.meter.directUp, &o.meter.directDown, RouteDirect), nil
		case routing.Block:
			o.blocked.Add(1)
			logx.Debug("route blocked target=%s", logx.Target(authority))
			return nil, ErrBlockedByRule
		case routing.Warp:
			// Through WARP alone while it carries the connections;
			// through Guardian otherwise, as if no rule had matched.
			if dial := warpDial.Load(); dial != nil {
				ctx, cancel := context.WithTimeout(context.Background(), directDialTimeout)
				defer cancel()
				conn, err := (*dial)(ctx, "tcp", authority)
				if err == nil {
					logx.Debug("route WARP target=%s", logx.Target(authority))
					return countRouted(conn, &o.meter.up, &o.meter.down, RouteWarp), nil
				}
				logx.Debug("route WARP failed; through Guardian target=%s err=%s", logx.Target(authority), logx.Err(err))
			}
		}
	}
	if _, push := pushServer(authority); push && !pinned {
		if conn, ok := o.openPush(authority, clientKey); ok {
			return conn, nil
		}
	}
	if conn, ok, err := o.openOtherPort(authority); ok {
		return conn, err
	}
	o.proxied.Add(1)
	if _, port, err := net.SplitHostPort(authority); err == nil && port == DNSPort && o.exchange != nil {
		if o.dnsNoted.CompareAndSwap(false, true) {
			logx.Info("DNS a client sends through the proxy (port 53, which Guardian does not connect to) is answered here, with DNS over HTTPS through Guardian")
		}
		logx.Debug("DNS through the proxy answered here target=%s", logx.Target(authority))
		client, server := net.Pipe()
		go serveDNS(server, o.exchange)
		return countRouted(client, &o.meter.up, &o.meter.down, RouteVPN), nil
	}
	authority = throughMozilla(authority)
	var conn net.Conn
	var err error
	if affinity, ok := o.upstream.(clientAffinityTunnelOpener); ok && clientKey != "" {
		conn, err = affinity.OpenTunnelForClient(authority, clientKey)
	} else {
		conn, err = o.upstream.OpenTunnel(authority)
	}
	if err != nil {
		return nil, err
	}
	return countRouted(conn, &o.meter.up, &o.meter.down, RouteVPN), nil
}

// openSystemDNS connects DNS over TLS directly, as the upstream proxy
// does not carry its port.
func (o *RoutedOpener) openSystemDNS(authority, clientKey string) (net.Conn, error) {
	o.direct.Add(1)
	ctx, cancel := context.WithTimeout(context.Background(), directDialTimeout)
	defer cancel()
	dial := o.dial
	if remoteClient(clientKey) && o.dialRemote != nil {
		dial = o.dialRemote
	}
	conn, err := dial(ctx, "tcp", authority)
	if err != nil {
		o.direct.Add(-1)
		logx.Debug("route direct: system DNS failed target=%s err=%s", logx.Target(authority), logx.Err(err))
		return nil, err
	}
	logx.Debug("route direct: system DNS target=%s", logx.Target(authority))
	return countRouted(conn, &o.meter.directUp, &o.meter.directDown, RouteDirect), nil
}

// WarpCarriesOtherPorts reports whether the connections to the ports
// Guardian does not connect to go through WARP now (openOtherPort).
func WarpCarriesOtherPorts() bool {
	return warpDial.Load() != nil && !warpOtherPortsOff.Load()
}

// openOtherPort sends a connection to a port Guardian does not connect to
// through WARP while it carries the connections (SetWarpOtherPorts): DNS
// to port 53 is answered here, and GitHub's SSH and Google's push server
// have their way through Guardian (Carried). ok is false when the
// connection is to go the usual way.
func (o *RoutedOpener) openOtherPort(authority string) (conn net.Conn, ok bool, err error) {
	host, port, err := net.SplitHostPort(authority)
	if err != nil || port == DNSPort || Carried(host, port) || warpOtherPortsOff.Load() {
		return nil, false, nil
	}
	dial := warpDial.Load()
	if dial == nil {
		return nil, false, nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), warpTunnelTimeout)
	defer cancel()
	conn, err = (*dial)(ctx, "tcp", authority)
	if err != nil {
		logx.Debug("route WARP failed: a port Guardian does not connect to target=%s err=%s", logx.Target(authority), logx.Err(err))
		return nil, true, &WarpError{err}
	}
	logx.Debug("route WARP: a port Guardian does not connect to target=%s", logx.Target(authority))
	return countRouted(conn, &o.meter.up, &o.meter.down, RouteWarp), true, nil
}
