package l3socks

import (
	"context"
	"errors"
	"fmt"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
)

const (
	dnsPort      = 53
	dnsUDPBuffer = 4096
	dnsMaxCache  = 512
	dnsMinTTL    = 30
	dnsMaxTTL    = 300
)

type cacheEntry struct {
	addr    netip.Addr
	expires time.Time
}

type resolver struct {
	stack   *stack.Stack
	servers []netip.Addr
	hasV4   bool
	hasV6   bool
	timeout time.Duration
	seq     atomic.Uint32
	mu      sync.Mutex
	cache   map[string]cacheEntry
}

func newResolver(s *stack.Stack, servers []netip.Addr, hasV4, hasV6 bool, timeout time.Duration) *resolver {
	if timeout <= 0 {
		timeout = 4 * time.Second
	}
	return &resolver{
		stack:   s,
		servers: servers,
		hasV4:   hasV4,
		hasV6:   hasV6,
		timeout: timeout,
		cache:   make(map[string]cacheEntry),
	}
}

func (r *resolver) Lookup(ctx context.Context, host string) (netip.Addr, error) {
	clean := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if clean == "" {
		return netip.Addr{}, errors.New("пустое имя хоста")
	}
	if literal, err := netip.ParseAddr(clean); err == nil {
		literal = literal.Unmap()
		if !r.allowed(literal) {
			return netip.Addr{}, fmt.Errorf("семейство адреса недоступно: %s", literal)
		}
		return literal, nil
	}
	if len(clean) > 253 || strings.ContainsAny(clean, " \t/\\") {
		return netip.Addr{}, errors.New("некорректное имя хоста")
	}
	if addr, ok := r.cached(clean); ok {
		return addr, nil
	}
	addr, ttl, err := r.resolve(ctx, clean)
	if err != nil {
		return netip.Addr{}, err
	}
	r.store(clean, addr, ttl)
	return addr, nil
}

func (r *resolver) allowed(addr netip.Addr) bool {
	if addr.Is4() {
		return r.hasV4
	}
	if addr.Is6() {
		return r.hasV6
	}
	return false
}

func (r *resolver) resolve(ctx context.Context, host string) (netip.Addr, uint32, error) {
	var lastErr error
	if r.hasV4 {
		addr, ttl, err := r.query(ctx, host, dnsmessage.TypeA)
		if err == nil {
			return addr, ttl, nil
		}
		lastErr = err
	}
	if r.hasV6 {
		addr, ttl, err := r.query(ctx, host, dnsmessage.TypeAAAA)
		if err == nil {
			return addr, ttl, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = errors.New("DNS: нет доступных серверов")
	}
	return netip.Addr{}, 0, lastErr
}

func (r *resolver) serversFor(qtype dnsmessage.Type) []netip.Addr {
	var out []netip.Addr
	for _, server := range r.servers {
		if qtype == dnsmessage.TypeA && server.Is4() && r.hasV4 {
			out = append(out, server)
		}
		if qtype == dnsmessage.TypeAAAA && server.Is6() && r.hasV6 {
			out = append(out, server)
		}
	}
	return out
}

func (r *resolver) query(ctx context.Context, host string, qtype dnsmessage.Type) (netip.Addr, uint32, error) {
	var lastErr error
	for _, server := range r.serversFor(qtype) {
		if err := ctx.Err(); err != nil {
			return netip.Addr{}, 0, err
		}
		id := uint16(r.seq.Add(1))
		query, err := packQuery(id, host, qtype)
		if err != nil {
			return netip.Addr{}, 0, err
		}
		reply, udpErr := r.exchangeUDP(ctx, server, query)
		if udpErr == nil {
			addrs, ttl, truncated, parseErr := r.parseReply(reply, id)
			if parseErr == nil && len(addrs) > 0 {
				return addrs[0], ttl, nil
			}
			if parseErr != nil {
				lastErr = parseErr
			} else if !truncated {
				lastErr = fmt.Errorf("DNS: нет записей %s", qtype)
				continue
			} else {
				lastErr = errors.New("DNS: усечённый ответ")
			}
		} else {
			lastErr = udpErr
		}
		reply, tcpErr := r.exchangeTCP(ctx, server, query)
		if tcpErr != nil {
			if lastErr == nil {
				lastErr = tcpErr
			}
			continue
		}
		addrs, ttl, _, parseErr := r.parseReply(reply, id)
		if parseErr == nil && len(addrs) > 0 {
			return addrs[0], ttl, nil
		}
		if parseErr != nil {
			lastErr = parseErr
		} else {
			lastErr = fmt.Errorf("DNS: нет записей %s", qtype)
		}
	}
	if lastErr == nil {
		lastErr = errors.New("DNS: серверы для семейства не заданы")
	}
	return netip.Addr{}, 0, lastErr
}

func networkFor(addr netip.Addr) tcpip.NetworkProtocolNumber {
	if addr.Is4() {
		return ipv4.ProtocolNumber
	}
	return ipv6.ProtocolNumber
}

func fullAddr(addr netip.Addr, port uint16) tcpip.FullAddress {
	return tcpip.FullAddress{Addr: tcpip.AddrFromSlice(addr.AsSlice()), Port: port, NIC: 1}
}

func (r *resolver) cached(host string) (netip.Addr, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	entry, ok := r.cache[host]
	if !ok || time.Now().After(entry.expires) {
		return netip.Addr{}, false
	}
	return entry.addr, true
}

func (r *resolver) store(host string, addr netip.Addr, ttl uint32) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.cache) >= dnsMaxCache {
		clear(r.cache)
	}
	r.cache[host] = cacheEntry{addr: addr, expires: time.Now().Add(time.Duration(ttl) * time.Second)}
}
