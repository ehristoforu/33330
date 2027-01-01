// Package resolver resolves the host names this program connects to itself
// (Mozilla's Fastly proxy servers and the account, Guardian, and server-list
// APIs) through configurable DNS servers: DNS over HTTPS, DNS over TLS, or
// plain DNS. On filtered networks the system resolver may return wrong
// answers; encrypted DNS avoids that.
//
// Names that SOCKS clients send are not resolved here: they travel inside
// the CONNECT request and Mozilla's exit resolves them.
package resolver

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	queryTimeout = 5 * time.Second
	minCacheTTL  = 30 * time.Second
	maxCacheTTL  = 10 * time.Minute
	// defaultTTL applies to answers whose TTL is unknown (DoT and plain DNS
	// through Go's resolver).
	defaultTTL = 5 * time.Minute
	// systemAfter is how long the servers have alone before the system is
	// asked too: where a network blocks them they never answer, and its own
	// DNS answers at once.
	systemAfter = time.Second
	// serversDownFor is how long, after the servers all failed, the system
	// is asked at once.
	serversDownFor = time.Minute
	// systemTTL keeps a system answer briefly: the servers may work again.
	systemTTL = time.Minute
)

// iranBlockPageV6 holds the IPv6 addresses of Iran's filtering page (its IPv4
// ones, 10.10.34.34-36, are private).
var iranBlockPageV6 = netip.MustParsePrefix("2001:4188:2:600:10:10:34:0/112")

// IsBlockPage reports whether a public name resolving to addr cannot be its
// real address: a filtering network's answer.
func IsBlockPage(addr netip.Addr) bool {
	addr = addr.Unmap()
	return addr.IsPrivate() || addr.IsLoopback() || addr.IsUnspecified() || addr.IsLinkLocalUnicast() || iranBlockPageV6.Contains(addr)
}

// server answers queries for one configured DNS server.
type server interface {
	lookup(ctx context.Context, host string) ([]netip.Addr, time.Duration, error)
	// lookup6 asks for the IPv6 addresses alone (AAAA).
	lookup6(ctx context.Context, host string) ([]netip.Addr, time.Duration, error)
	// exchange sends a DNS message and returns the reply as it is.
	exchange(ctx context.Context, msg []byte) ([]byte, error)
	String() string
}

// Resolver looks names up through its servers concurrently, uses the first
// answer, caches it, and optionally asks the system resolver too when they are
// slow or fail.
type Resolver struct {
	servers  []server
	fallback bool
	// system is the system resolver.
	system func(ctx context.Context, host string) (Result, error)

	mu    sync.Mutex
	cache map[string]cacheEntry
	// serversFailed is when the servers last all failed; zero once they
	// answer again.
	serversFailed time.Time
}

type cacheEntry struct {
	addrs   []netip.Addr
	source  string
	expires time.Time
}

// New builds a resolver from server specifications:
//
//	https://1.1.1.1/dns-query   DNS over HTTPS
//	tls://1.1.1.1               DNS over TLS (port 853 unless given)
//	udp://8.8.8.8, 8.8.8.8:53   plain DNS (TCP when an answer is truncated)
//
// No servers means the system resolver.
func New(specs []string, fallbackToSystem bool) (*Resolver, error) {
	r := &Resolver{fallback: fallbackToSystem, system: systemLookup, cache: make(map[string]cacheEntry)}
	for _, spec := range specs {
		spec = strings.TrimSpace(spec)
		if spec == "" {
			continue
		}
		s, err := parseServer(spec)
		if err != nil {
			return nil, err
		}
		r.servers = append(r.servers, s)
	}
	return r, nil
}

// Validate reports whether every specification can be parsed.
func Validate(specs []string) error {
	_, err := New(specs, true)
	return err
}

func parseServer(spec string) (server, error) {
	lower := strings.ToLower(spec)
	switch {
	case strings.HasPrefix(lower, "https://"):
		u, err := url.Parse(spec)
		if err != nil || u.Host == "" {
			return nil, fmt.Errorf("invalid DNS-over-HTTPS URL %q", spec)
		}
		if u.Path == "" || u.Path == "/" {
			u.Path = "/dns-query"
		}
		return newDoHServer(u.String()), nil
	case strings.HasPrefix(lower, "tls://"):
		host, port, err := hostPort(spec[len("tls://"):], "853")
		if err != nil {
			return nil, fmt.Errorf("invalid DNS-over-TLS server %q: %w", spec, err)
		}
		return newStreamServer("tls", host, port), nil
	case strings.HasPrefix(lower, "udp://"), strings.HasPrefix(lower, "tcp://"):
		host, port, err := hostPort(spec[len("udp://"):], "53")
		if err != nil {
			return nil, fmt.Errorf("invalid DNS server %q: %w", spec, err)
		}
		if _, err := netip.ParseAddr(host); err != nil {
			return nil, fmt.Errorf("DNS server %q must be an IP address", spec)
		}
		return newStreamServer(lower[:3], host, port), nil
	case strings.Contains(spec, "://"):
		return nil, fmt.Errorf("unsupported DNS server %q (use https://, tls://, udp://, or an IP address)", spec)
	}
	host, port, err := hostPort(spec, "53")
	if err != nil {
		return nil, fmt.Errorf("invalid DNS server %q: %w", spec, err)
	}
	if _, err := netip.ParseAddr(host); err != nil {
		return nil, fmt.Errorf("DNS server %q must be an IP address or a URL", spec)
	}
	return newStreamServer("udp", host, port), nil
}

// hostPort splits "host", "host:port", "[v6]", or "[v6]:port".
func hostPort(s, defaultPort string) (string, string, error) {
	s = strings.TrimSuffix(strings.TrimSpace(s), "/")
	if s == "" {
		return "", "", errors.New("empty address")
	}
	if host, port, err := net.SplitHostPort(s); err == nil {
		return strings.Trim(host, "[]"), port, nil
	}
	if _, err := netip.ParseAddr(s); err == nil {
		return s, defaultPort, nil
	}
	if strings.HasPrefix(s, "[") && strings.HasSuffix(s, "]") {
		return strings.Trim(s, "[]"), defaultPort, nil
	}
	if strings.Contains(s, ":") {
		return "", "", errors.New("bad host:port")
	}
	return s, defaultPort, nil
}

// System reports whether the resolver only uses the system resolver.
func (r *Resolver) System() bool { return r == nil || len(r.servers) == 0 }

// String describes the configuration for logs.
func (r *Resolver) String() string {
	if r.System() {
		return "system"
	}
	names := make([]string, len(r.servers))
	for i, s := range r.servers {
		names[i] = s.String()
	}
	text := strings.Join(names, ", ")
	if r.fallback {
		text += " (system fallback)"
	}
	return text
}

// Result is a lookup outcome with the server that answered.
type Result struct {
	Addrs  []netip.Addr
	Source string
	Cached bool
}

// Lookup resolves host to IP addresses.
func (r *Resolver) Lookup(ctx context.Context, host string) (Result, error) {
	host = strings.TrimSuffix(strings.ToLower(strings.TrimSpace(host)), ".")
	if addr, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil {
		return Result{Addrs: []netip.Addr{addr}, Source: "literal"}, nil
	}
	if r.System() || host == "localhost" {
		return systemLookup(ctx, host)
	}
	r.mu.Lock()
	if entry, ok := r.cache[host]; ok && time.Now().Before(entry.expires) {
		r.mu.Unlock()
		return Result{Addrs: entry.addrs, Source: entry.source, Cached: true}, nil
	}
	r.mu.Unlock()

	if r.fallback {
		return r.lookupWithSystem(ctx, host)
	}
	result, ttl, err := r.race(ctx, host)
	if err != nil {
		if !errors.Is(ctx.Err(), context.Canceled) {
			// A deadline that ran out is the servers not answering too.
			err = serversOnlyError{err}
		}
		return Result{}, err
	}
	r.remember(host, result, clampTTL(ttl))
	return result, nil
}

func (r *Resolver) remember(host string, result Result, ttl time.Duration) {
	r.mu.Lock()
	r.cache[host] = cacheEntry{addrs: result.Addrs, source: result.Source, expires: time.Now().Add(ttl)}
	r.mu.Unlock()
}

// ipv6Key is a name's cache key for its IPv6 addresses (LookupIPv6).
const ipv6Key = "[ipv6] "

// LookupIPv6 resolves host's IPv6 addresses alone. Lookup asks the servers
// for them only when a name has no IPv4 address; a connection kept to IPv6
// (tcp6, udp6) asks here.
func (r *Resolver) LookupIPv6(ctx context.Context, host string) (Result, error) {
	host = strings.TrimSuffix(strings.ToLower(strings.TrimSpace(host)), ".")
	if addr, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil {
		return Result{Addrs: KeepFamily("ip6", []netip.Addr{addr}), Source: "literal"}, nil
	}
	if r.System() || host == "localhost" {
		result, err := systemLookup(ctx, host)
		result.Addrs = KeepFamily("ip6", result.Addrs)
		return result, err
	}
	r.mu.Lock()
	if entry, ok := r.cache[ipv6Key+host]; ok && time.Now().Before(entry.expires) {
		r.mu.Unlock()
		return Result{Addrs: entry.addrs, Source: entry.source, Cached: true}, nil
	}
	r.mu.Unlock()
	result, ttl, err := r.raceWith(ctx, host, server.lookup6)
	if err != nil {
		if !r.fallback {
			if !errors.Is(ctx.Err(), context.Canceled) {
				// A deadline that ran out is the servers not answering too.
				err = serversOnlyError{err}
			}
			return Result{}, err
		}
		system, sysErr := r.system(ctx, host)
		if sysErr != nil {
			return Result{}, err
		}
		system.Addrs, system.Source = KeepFamily("ip6", system.Addrs), "system (fallback)"
		return system, nil
	}
	r.remember(ipv6Key+host, result, clampTTL(ttl))
	return result, nil
}
