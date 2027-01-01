package resolver

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/egress"
)

// LookupNetIP resolves host through the installed resolver, IPv4 first.
func LookupNetIP(ctx context.Context, host string) ([]netip.Addr, error) {
	result, err := Current().Lookup(ctx, host)
	if err != nil {
		return nil, err
	}
	return orderAddrs(result.Addrs), nil
}

// LookupNetIPBoth resolves host's IPv4 and IPv6 addresses at once (the
// IPv6 ones with LookupIPv6) and interleaves them, IPv4 first: the order
// to try them in when both versions are welcome (dual-stack, RFC 8305).
// It fails only when neither version has an address.
func LookupNetIPBoth(ctx context.Context, host string) ([]netip.Addr, error) {
	return Current().lookupBoth(ctx, host)
}

func (r *Resolver) lookupBoth(ctx context.Context, host string) ([]netip.Addr, error) {
	type answer struct {
		addrs []netip.Addr
		err   error
	}
	v6 := make(chan answer, 1)
	go func() {
		result, err := r.LookupIPv6(ctx, host)
		v6 <- answer{result.Addrs, err}
	}()
	result, err4 := r.Lookup(ctx, host)
	a6 := <-v6
	addrs := interleave(KeepFamily("ip4", orderAddrs(result.Addrs)), orderAddrs(a6.addrs))
	if len(addrs) == 0 {
		if err4 != nil {
			return nil, err4
		}
		if a6.err != nil {
			return nil, a6.err
		}
		return nil, fmt.Errorf("no addresses for %s", host)
	}
	return addrs, nil
}

// interleave takes from a and b in turn, a first.
func interleave(a, b []netip.Addr) []netip.Addr {
	out := make([]netip.Addr, 0, len(a)+len(b))
	for i := 0; i < len(a) || i < len(b); i++ {
		if i < len(a) {
			out = append(out, a[i])
		}
		if i < len(b) {
			out = append(out, b[i])
		}
	}
	return out
}

// DialBoth connects over TCP to the first of host's IPv4 and IPv6
// addresses to answer, tried interleaved (LookupNetIPBoth). Through the
// upstream proxy, the proxy picks; with the system resolver, Go's dialer
// tries both versions itself.
func DialBoth(ctx context.Context, address string) (net.Conn, error) {
	if p := upstreamFor(ctx); p != nil {
		return p.dial.DialContext(ctx, "tcp", address)
	}
	r := Current()
	d := egress.Dialer(0)
	if r.System() {
		return d.DialContext(ctx, "tcp", address)
	}
	host, port, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	addrs, err := r.lookupBoth(ctx, host)
	if err != nil {
		return nil, err
	}
	return dialRace(ctx, d.DialContext, "tcp", port, addrs, dialStagger)
}

// LookupNetIPFamily is LookupNetIP kept to network's IP version (see
// KeepFamily); the IPv6 addresses come from LookupIPv6.
func LookupNetIPFamily(ctx context.Context, host, network string) ([]netip.Addr, error) {
	if strings.HasSuffix(network, "6") {
		result, err := Current().LookupIPv6(ctx, host)
		if err != nil {
			return nil, err
		}
		return orderAddrs(result.Addrs), nil
	}
	addrs, err := LookupNetIP(ctx, host)
	return KeepFamily(network, addrs), err
}
