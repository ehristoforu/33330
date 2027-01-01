package resolver

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/egress"
)

// DialContext resolves the host of address and connects to its addresses
// in turn.
func (r *Resolver) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	return r.dial(ctx, 0, network, address)
}

// DialWithin is DialContext with wait as the limit for connecting, after the
// name is known. The name has its own time, every server's and then the
// system's, so a name the servers are slow to give does not read as a server
// that cannot be reached.
func (r *Resolver) DialWithin(ctx context.Context, wait time.Duration, network, address string) (net.Conn, error) {
	return r.dial(ctx, wait, network, address)
}

// dial connects within wait after the name is known; 0 means ctx alone limits
// it.
func (r *Resolver) dial(ctx context.Context, wait time.Duration, network, address string) (net.Conn, error) {
	d := egress.Dialer(0)
	limit := func() (context.Context, context.CancelFunc) {
		if wait <= 0 {
			return ctx, func() {}
		}
		return context.WithTimeout(ctx, wait)
	}
	if r.System() {
		ctx, cancel := limit()
		defer cancel()
		return d.DialContext(ctx, network, address)
	}
	host, port, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	var addrs []netip.Addr
	if strings.HasSuffix(network, "6") {
		result, err := r.LookupIPv6(ctx, host)
		if err != nil {
			return nil, err
		}
		addrs = orderAddrs(result.Addrs)
	} else {
		result, err := r.Lookup(ctx, host)
		if err != nil {
			return nil, err
		}
		addrs = KeepFamily(network, orderAddrs(result.Addrs))
	}
	if len(addrs) == 0 {
		return nil, fmt.Errorf("%s has no %s address", host, familyName(network))
	}
	ctx, cancel := limit()
	defer cancel()
	return dialRace(ctx, d.DialContext, network, port, addrs, dialStagger)
}

// KeepFamily keeps the addresses of network's IP version: IPv4 alone for
// "tcp4", "udp4", and "ip4", IPv6 alone for "tcp6", "udp6", and "ip6", all
// of them else.
func KeepFamily(network string, addrs []netip.Addr) []netip.Addr {
	if !strings.HasSuffix(network, "4") && !strings.HasSuffix(network, "6") {
		return addrs
	}
	v4 := strings.HasSuffix(network, "4")
	out := make([]netip.Addr, 0, len(addrs))
	for _, a := range addrs {
		if a.Unmap().Is4() == v4 {
			out = append(out, a)
		}
	}
	return out
}

func familyName(network string) string {
	if strings.HasSuffix(network, "6") {
		return "IPv6"
	}
	return "IPv4"
}

const (
	// dialStagger is how long a connection waits on one of a name's
	// addresses before it tries the next one too (Happy Eyeballs, RFC 8305).
	// Some networks drop a few of a name's addresses without an answer:
	// waiting on such an address for the whole timeout would fail the
	// sign-in and the pass renewal whenever DNS listed it first.
	dialStagger = 300 * time.Millisecond

	// failedAddrFor is how long an address that refused or failed a
	// connection goes to the end of its name's list.
	failedAddrFor = 10 * time.Minute
)

// failedAddrs maps a netip.Addr to the time until which it goes last.
var failedAddrs sync.Map

func addrFailed(a netip.Addr) bool {
	v, ok := failedAddrs.Load(a)
	if !ok {
		return false
	}
	if time.Now().After(v.(time.Time)) {
		failedAddrs.Delete(a)
		return false
	}
	return true
}

type dialFunc func(ctx context.Context, network, address string) (net.Conn, error)

// dialRace connects to the first of addrs that answers: it starts with the
// first, and starts the next one at once when an attempt fails, or after
// stagger while the earlier ones have not answered. The attempts still
// running when one connects are cancelled, and closed if they connect
// anyway.
func dialRace(ctx context.Context, dial dialFunc, network, port string, addrs []netip.Addr, stagger time.Duration) (net.Conn, error) {
	if len(addrs) == 0 {
		return nil, errors.New("no addresses to connect to")
	}
	ctx, cancel := context.WithCancel(ctx)
	type result struct {
		conn net.Conn
		err  error
		addr netip.Addr
	}
	results := make(chan result, len(addrs))
	started, running := 0, 0
	start := func() {
		a := addrs[started]
		started++
		running++
		go func() {
			conn, err := dial(ctx, network, net.JoinHostPort(a.String(), port))
			results <- result{conn, err, a}
		}()
	}
	finish := func() {
		cancel()
		go func(n int) {
			for ; n > 0; n-- {
				if r := <-results; r.conn != nil {
					r.conn.Close()
				}
			}
		}(running)
	}

	start()
	next := time.NewTimer(stagger)
	defer next.Stop()
	var lastErr error
	for {
		select {
		case r := <-results:
			running--
			if r.err == nil {
				failedAddrs.Delete(r.addr)
				finish()
				return r.conn, nil
			}
			lastErr = r.err
			if ctx.Err() != nil {
				finish()
				return nil, lastErr
			}
			failedAddrs.Store(r.addr, time.Now().Add(failedAddrFor))
			if started < len(addrs) {
				start()
				next.Reset(stagger)
			} else if running == 0 {
				finish()
				return nil, lastErr
			}
		case <-next.C:
			if started < len(addrs) {
				start()
				next.Reset(stagger)
			}
		case <-ctx.Done():
			// The time is up: an attempt still running ends at once, and its
			// error (a dial timeout) is the one to give.
			r := <-results
			running--
			if r.err == nil {
				finish()
				return r.conn, nil
			}
			finish()
			return nil, r.err
		}
	}
}

// orderAddrs puts IPv4 addresses first, IPv6 being often unusable on the
// networks this program targets, and the addresses that failed lately
// last.
func orderAddrs(addrs []netip.Addr) []netip.Addr {
	out := make([]netip.Addr, 0, len(addrs))
	for _, failed := range []bool{false, true} {
		for _, v4 := range []bool{true, false} {
			for _, a := range addrs {
				if a.Is4() == v4 && addrFailed(a) == failed {
					out = append(out, a)
				}
			}
		}
	}
	return out
}
