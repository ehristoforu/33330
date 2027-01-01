package resolver

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync/atomic"
	"time"

	"golang.org/x/net/proxy"
)

// The process-wide resolver; nil means the system resolver.
var current atomic.Pointer[Resolver]

// Set installs r for every dial in the process; nil restores the system
// resolver.
func Set(r *Resolver) { current.Store(r) }

// Current returns the installed resolver (nil means the system resolver).
func Current() *Resolver { return current.Load() }

// Dial connects through the upstream proxy when one is set, otherwise through
// the installed resolver.
func Dial(ctx context.Context, network, address string) (net.Conn, error) {
	if p := upstreamFor(ctx); p != nil {
		return p.dial.DialContext(ctx, network, address)
	}
	return Current().DialContext(ctx, network, address)
}

// DialWithin is Dial with wait as the limit for connecting, after the name is
// known. Through the upstream proxy only ctx limits it: the proxy reaches the
// server in its own time, and a slow way there is what it is for.
func DialWithin(ctx context.Context, wait time.Duration, network, address string) (net.Conn, error) {
	if p := upstreamFor(ctx); p != nil {
		return p.dial.DialContext(ctx, network, address)
	}
	return Current().DialWithin(ctx, wait, network, address)
}

// upstreamProxy is the user's own SOCKS5 proxy (network.upstream_proxy).
type upstreamProxy struct {
	address string
	dial    proxy.ContextDialer
}

var upstream atomic.Pointer[upstreamProxy]

// throughKey carries, in a context, the proxy that Dial, DialWithin and
// DialBoth use in place of the upstream proxy set for all (Through).
type throughKey struct{}

// Through returns ctx whose connections (Dial, DialWithin, DialBoth) go
// through the SOCKS5 proxy at address, whatever the upstream proxy set for
// all: one measurement through WARP while the connections go directly.
func Through(ctx context.Context, address string) (context.Context, error) {
	dial, err := socks5Dialer(address, "", "")
	if err != nil {
		return ctx, err
	}
	return context.WithValue(ctx, throughKey{}, &upstreamProxy{address: address, dial: dial}), nil
}

// upstreamFor is the proxy ctx's connections go through: Through's, else
// the one set for all; nil for none.
func upstreamFor(ctx context.Context) *upstreamProxy {
	if p, ok := ctx.Value(throughKey{}).(*upstreamProxy); ok {
		return p
	}
	return upstream.Load()
}

// proxyForward opens the connection to the upstream proxy itself: a name
// through the installed resolver, and outside a running TUN.
type proxyForward struct{}

func (proxyForward) Dial(network, address string) (net.Conn, error) {
	return Current().DialContext(context.Background(), network, address)
}

func (proxyForward) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	return Current().DialContext(ctx, network, address)
}

// SetUpstreamProxy sends the connections of Dial and DialWithin through the
// proxy at address from now on, with the login if username is set; the
// proxy resolves the names they ask for. kind is "socks5", "http" (HTTP
// CONNECT), or "" to find out which it speaks (NewProxyDialer). An empty
// address connects directly.
func SetUpstreamProxy(kind, address, username, password string) error {
	if address == "" {
		upstream.Store(nil)
		return nil
	}
	dial, err := NewProxyDialer(kind, address, username, password)
	if err != nil {
		return err
	}
	upstream.Store(&upstreamProxy{address: address, dial: dial})
	return nil
}

// NewProxyDialer dials through the proxy at address, with the login if
// username is set; the proxy resolves the names. kind is "socks5", "http"
// (HTTP CONNECT), or "" to find out at the first connection which of the
// two the proxy speaks, SOCKS5 first (DetectProxy), and again after a
// connection through it fails. The proxy itself is reached as proxyForward
// reaches it.
func NewProxyDialer(kind, address, username, password string) (proxy.ContextDialer, error) {
	switch kind {
	case "":
		return &autoProxy{address: address, username: username, password: password}, nil
	case "http":
		return httpConnect{address: address, username: username, password: password}, nil
	case "socks5":
		return socks5Dialer(address, username, password)
	}
	return nil, fmt.Errorf("unknown proxy kind %q", kind)
}

func socks5Dialer(address, username, password string) (proxy.ContextDialer, error) {
	var auth *proxy.Auth
	if username != "" {
		auth = &proxy.Auth{User: username, Password: password}
	}
	d, err := proxy.SOCKS5("tcp", address, auth, proxyForward{})
	if err != nil {
		return nil, err
	}
	dial, ok := d.(proxy.ContextDialer)
	if !ok {
		return nil, errors.New("the SOCKS5 dialer cannot take a context")
	}
	return dial, nil
}

// UpstreamProxy is the address of the upstream proxy in use; "" for none.
func UpstreamProxy() string {
	if p := upstream.Load(); p != nil {
		return p.address
	}
	return ""
}

// UpstreamProxyFor is UpstreamProxy for ctx's connections (Through).
func UpstreamProxyFor(ctx context.Context) string {
	if p := upstreamFor(ctx); p != nil {
		return p.address
	}
	return ""
}
