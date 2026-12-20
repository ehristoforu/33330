package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/net2share/vaydns/client"
)

// utlsDistribution is vaydns-client's default fingerprint mix for DoH/DoT.
const utlsDistribution = "4*random,3*Firefox_120,1*Firefox_105,3*Chrome_120,1*Chrome_102,1*iOS_14,1*iOS_13"

// parseResolver reads the resolver forms the apps share: "1.1.1.1",
// "1.1.1.1:53", "udp://1.1.1.1:53", "https://dns.example/dns-query" (DoH)
// and "tls://dns.example:853" (DoT).
func parseResolver(spec string) (client.Resolver, error) {
	spec = strings.TrimSpace(spec)
	switch {
	case strings.HasPrefix(spec, "https://"):
		if _, err := url.Parse(spec); err != nil {
			return client.Resolver{}, err
		}
		return client.NewResolver(client.ResolverTypeDOH, spec)
	case strings.HasPrefix(spec, "tls://"):
		return client.NewResolver(client.ResolverTypeDOT, withPort(strings.TrimPrefix(spec, "tls://"), "853"))
	default:
		return client.NewResolver(client.ResolverTypeUDP, withPort(strings.TrimPrefix(spec, "udp://"), "53"))
	}
}

func withPort(host, port string) string {
	if _, _, err := net.SplitHostPort(host); err == nil {
		return host
	}
	return net.JoinHostPort(strings.Trim(host, "[]"), port)
}

const dnsResolverHandshakeTimeout = 7 * time.Second

// dnsTunnel keeps one KCP/Noise/smux session through a resolver and rebuilds
// it, racing the configured resolvers when a session is needed.
type dnsTunnel struct {
	cfg       config
	resolvers []string
	mu        sync.Mutex
	tunnel    *client.Tunnel
	current   int
	closed    bool
}

func newDNSTunnel(c config) (*dnsTunnel, error) {
	t := &dnsTunnel{cfg: c, resolvers: c.resolverList()}
	if len(t.resolvers) == 0 {
		return nil, errors.New("no resolvers configured")
	}
	if _, err := t.build(0); err != nil {
		return nil, err
	}
	return t, nil
}

func duration(value string) time.Duration {
	if d, err := time.ParseDuration(strings.TrimSpace(value)); err == nil && d > 0 {
		return d
	}
	return 0
}

// build validates the profile and makes a tunnel for the given resolver.
func (t *dnsTunnel) build(index int) (*client.Tunnel, error) {
	resolver, err := parseResolver(t.resolvers[index%len(t.resolvers)])
	if err != nil {
		return nil, fmt.Errorf("resolver: %w", err)
	}
	if resolver.ResolverType != client.ResolverTypeUDP {
		if id, err := client.SampleUTLSDistribution(utlsDistribution); err == nil {
			resolver.UTLSClientHelloID = id
		}
	}
	server, err := client.NewTunnelServer(t.cfg.Domain, t.cfg.Pubkey)
	if err != nil {
		return nil, err
	}
	// DNSTT is VayDNS's wire compatibility mode (8-byte ClientID, dnstt padding).
	server.DnsttCompat = t.cfg.Type == "dnstt" || t.cfg.DnsttCompat
	server.ClientIDSize = t.cfg.ClientIDSize
	server.RecordType = t.cfg.RecordType
	tunnel, err := client.NewTunnel(resolver, server)
	if err != nil {
		return nil, err
	}
	tunnel.IdleTimeout = duration(t.cfg.IdleTimeout)
	tunnel.KeepAlive = duration(t.cfg.Keepalive)
	tunnel.HandshakeTimeout = dnsResolverHandshakeTimeout
	return tunnel, nil
}

func (t *dnsTunnel) connectAt(index int) (*client.Tunnel, error) {
	tunnel, err := t.build(index)
	if err != nil {
		return nil, err
	}
	steps := []func() error{
		tunnel.InitiateResolverConnection,
		func() error { return tunnel.InitiateDNSPacketConn(tunnel.TunnelServer.Addr) },
		func() error { return tunnel.InitiateKCPConn(0) },
		tunnel.InitiateNoiseChannel,
		tunnel.InitiateSmuxSession,
	}
	for _, step := range steps {
		if err := step(); err != nil {
			_ = tunnel.Close()
			return nil, err
		}
	}
	return tunnel, nil
}

type resolverAttempt struct {
	index  int
	tunnel *client.Tunnel
	err    error
}

func (t *dnsTunnel) connectRace(ctx context.Context) (*client.Tunnel, error) {
	count := len(t.resolvers)
	results := make(chan resolverAttempt, count)
	start := t.current % count
	for offset := 0; offset < count; offset++ {
		index := (start + offset) % count
		go func(index int) {
			if err := ctx.Err(); err != nil {
				results <- resolverAttempt{index: index, err: err}
				return
			}
			tunnel, err := t.connectAt(index)
			results <- resolverAttempt{index: index, tunnel: tunnel, err: err}
		}(index)
	}
	drain := func(left int) {
		for i := 0; i < left; i++ {
			attempt := <-results
			if attempt.tunnel != nil {
				_ = attempt.tunnel.Close()
			}
		}
	}
	var lastErr error
	remaining := count
	for remaining > 0 {
		select {
		case <-ctx.Done():
			go drain(remaining)
			return nil, ctx.Err()
		case attempt := <-results:
			remaining--
			if attempt.err == nil {
				go drain(remaining)
				t.current = attempt.index
				log.Printf("[DNS] session established via resolver %d/%d", attempt.index+1, count)
				return attempt.tunnel, nil
			}
			lastErr = attempt.err
			log.Printf("[DNS] resolver %d/%d failed: %v", attempt.index+1, count, attempt.err)
		}
	}
	return nil, fmt.Errorf("all resolvers failed: %w", lastErr)
}

func (t *dnsTunnel) Open(ctx context.Context) (net.Conn, error) {
	for attempt := 0; attempt < 2; attempt++ {
		t.mu.Lock()
		if t.closed {
			t.mu.Unlock()
			return nil, net.ErrClosed
		}
		tunnel := t.tunnel
		if tunnel == nil {
			built, err := t.connectRace(ctx)
			if err != nil {
				t.mu.Unlock()
				return nil, fmt.Errorf("session: %w", err)
			}
			if t.closed {
				_ = built.Close()
				t.mu.Unlock()
				return nil, net.ErrClosed
			}
			t.tunnel = built
			tunnel = built
		}
		t.mu.Unlock()

		stream, err := tunnel.OpenStream()
		if err == nil {
			return stream, nil
		}
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		// A stream that cannot open means the session is gone: rebuild it once.
		log.Printf("[DNS] session lost: %v", err)
		t.mu.Lock()
		if t.tunnel == tunnel {
			_ = tunnel.Close()
			t.tunnel = nil
		}
		t.mu.Unlock()
	}
	return nil, errors.New("session could not be rebuilt")
}

func (t *dnsTunnel) Close() error {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.closed = true
	if t.tunnel != nil {
		return t.tunnel.Close()
	}
	return nil
}
