package daemon

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/http/httptrace"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/controlplane"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/hellosplit"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

const (
	apiRelayDialTimeout = 20 * time.Second
	directWait          = 4 * time.Second
	relayFirstFor       = 10 * time.Minute
)

type resolverDialer struct{ timeout time.Duration }

func (d resolverDialer) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(ctx, d.timeout)
	defer cancel()
	conn, err := resolver.Dial(ctx, network, address)
	if err != nil {
		return nil, err
	}
	return hellosplit.Wrap(conn), nil
}

func (d resolverDialer) Dial(network, address string) (net.Conn, error) {
	return d.DialContext(context.Background(), network, address)
}

func configureDNS(cfg config.DNS) error {
	r, err := resolver.New(cfg.Servers, cfg.FallbackToSystem)
	if err != nil {
		return err
	}
	if r.System() {
		resolver.Set(nil)
		logx.Info("DNS: system resolver")
		return nil
	}
	resolver.Set(r)
	logx.Info("DNS: servers=%s", r)
	return nil
}

var apiRelayTransport http.RoundTripper

func applyNetwork(cfg config.Config) error {
	if err := configureDNS(cfg.DNS); err != nil {
		return fmt.Errorf("dns.servers: %w", err)
	}
	proxy.SetUpstreamIPVersion(cfg.Proxy.IPVersion)
	if err := configureAPIRelay(cfg.Network); err != nil {
		return fmt.Errorf("network: %w", err)
	}
	return nil
}

func configureAPIRelay(n config.Network) error {
	hellosplit.Set(n.HelloSplit)
	if err := proxy.SetEdge(n.Edge); err != nil {
		return fmt.Errorf("network.edge: %w", err)
	}
	if err := resolver.SetUpstreamProxy(n.UpstreamProxyKind(), n.UpstreamProxyInUse(), n.UpstreamProxyUsername, n.UpstreamProxyPassword); err != nil {
		return fmt.Errorf("network.upstream_proxy: %w", err)
	}
	proxy.SetWarpDial(nil)
	proxy.SetWarpUDP(nil, false)
	proxy.SetWarpOtherPorts(true)
	guardian.SetRegionRecovery(nil)

	raw := strings.TrimSpace(n.APIRelayInUse())
	if raw == "" {
		if apiRelayTransport != nil && controlplane.Transport() == apiRelayTransport {
			controlplane.SetTransport(nil)
		}
		apiRelayTransport = nil
		return nil
	}
	if err := config.ValidateRelay(raw); err != nil {
		return err
	}
	relay, err := url.Parse(raw)
	if err != nil {
		return err
	}
	dialer := resolverDialer{timeout: apiRelayDialTimeout}
	base := &http.Transport{
		DialContext:           dialer.DialContext,
		TLSClientConfig:       &tls.Config{MinVersion: tls.VersionTLS12},
		MaxIdleConns:          8,
		IdleConnTimeout:       2 * time.Minute,
		TLSHandshakeTimeout:   apiRelayDialTimeout,
		ResponseHeaderTimeout: 45 * time.Second,
	}
	if n.APIRelayECH != config.RelayECHOff && strings.TrimSpace(n.APIRelayECH) != "" {
		ech, err := newECHDialer(relay.Hostname(), n, dialer.DialContext)
		if err != nil {
			return fmt.Errorf("network.api_relay_ech: %w", err)
		}
		base.DialTLSContext = ech.DialTLSContext
	}
	transport := &relayFallback{
		direct: controlplane.QuickTransport(directWait),
		relay:  &relayTransport{relay: relay, base: base},
	}
	controlplane.SetTransport(transport)
	apiRelayTransport = transport
	logx.Info("control plane API requests sent directly, and through relay=%s when that fails", relay.Host)
	return nil
}

type relayFallback struct {
	direct http.RoundTripper
	relay  *relayTransport

	mu         sync.Mutex
	relayUntil time.Time
}

func (*relayFallback) AllowsRenewalTunnel() bool { return true }

func (t *relayFallback) RoundTrip(req *http.Request) (*http.Response, error) {
	if guardian.UsesTokenRoutes(req) {
		return guardian.DoTokenRoutes(req, t.tryGuardianRelay)
	}
	first, second := http.RoundTripper(t.direct), http.RoundTripper(t.relay)
	if t.relayFirst() {
		first, second = second, first
	}
	resp, why, err := t.try(first, req)
	if why == "" {
		return resp, err
	}
	if first == t.direct {
		t.useRelay(why)
	}
	retry, _, retryErr := t.try(second, req)
	if first == t.relay && retryErr == nil {
		t.clearRelay()
	}
	if retryErr != nil && err != nil {
		return nil, fmt.Errorf("%w; %s: %w", err, t.relay.relay.Host, retryErr)
	}
	return retry, retryErr
}

func (t *relayFallback) tryGuardianRelay(req *http.Request) (*http.Response, error) {
	resp, _, err := t.try(t.relay, req)
	return resp, err
}

func (t *relayFallback) try(rt http.RoundTripper, req *http.Request) (*http.Response, string, error) {
	out := req.Clone(req.Context())
	if req.Body != nil && req.GetBody != nil {
		body, err := req.GetBody()
		if err != nil {
			return nil, "", err
		}
		out.Body = body
	}
	var connected atomic.Bool
	out = out.WithContext(httptrace.WithClientTrace(out.Context(), &httptrace.ClientTrace{
		GotConn: func(httptrace.GotConnInfo) { connected.Store(true) },
	}))
	resp, err := rt.RoundTrip(out)
	retryable := req.Body == nil || req.GetBody != nil
	switch {
	case err != nil && !connected.Load() && req.Context().Err() == nil && retryable:
		return nil, logx.Err(err), err
	case err == nil && resp.StatusCode == http.StatusUnavailableForLegalReasons && retryable:
		resp.Body.Close()
		return nil, "HTTP 451", fmt.Errorf("%s: HTTP 451", req.URL.Host)
	}
	if resp != nil {
		resp.Request = req
	}
	return resp, "", err
}

func (t *relayFallback) relayFirst() bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	if time.Now().After(t.relayUntil) {
		if !t.relayUntil.IsZero() {
			logx.Info("control plane: trying Guardian directly again")
		}
		t.relayUntil = time.Time{}
		return false
	}
	return true
}

func (t *relayFallback) useRelay(why string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.relayUntil.IsZero() {
		logx.Warn("control plane: Guardian not reached directly, through relay=%s for %s err=%s", t.relay.relay.Host, relayFirstFor, why)
	}
	t.relayUntil = time.Now().Add(relayFirstFor)
}

func (t *relayFallback) clearRelay() {
	t.mu.Lock()
	t.relayUntil = time.Time{}
	t.mu.Unlock()
}

type relayTransport struct {
	relay *url.URL
	base  http.RoundTripper
}

func (t *relayTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	target := *t.relay
	query := target.Query()
	query.Set("url", req.URL.String())
	target.RawQuery = query.Encode()
	out := req.Clone(req.Context())
	out.URL = &target
	out.Host = ""
	resp, err := t.base.RoundTrip(out)
	if err != nil {
		return nil, fmt.Errorf("API relay %s: %w", t.relay.Host, err)
	}
	if reason := resp.Header.Get("X-Relay-Error"); reason != "" {
		resp.Body.Close()
		return nil, fmt.Errorf("API relay %s refused %s: %s", t.relay.Host, req.URL.Host, reason)
	}
	resp.Request = req
	return resp, nil
}

const (
	echKeyMinTTL = time.Minute
	echKeyMaxTTL = time.Hour
	echKeyRetry  = time.Minute
)

type echDialer struct {
	host    string
	require bool
	keyName string
	fixed   []byte

	dial   func(ctx context.Context, network, address string) (net.Conn, error)
	lookup func(ctx context.Context, host string) ([]byte, time.Duration, error)

	mu       sync.Mutex
	key      []byte
	expires  time.Time
	keyErr   error
	reported string
}

func newECHDialer(host string, n config.Network, dial func(context.Context, string, string) (net.Conn, error)) (*echDialer, error) {
	name, key, err := config.ParseECHSource(n.APIRelayECHConfig)
	if err != nil {
		return nil, err
	}
	if name == "" {
		name = host
	}
	return &echDialer{
		host:    host,
		require: n.APIRelayECH == config.RelayECHRequire,
		keyName: name,
		fixed:   key,
		dial:    dial,
		lookup:  resolver.LookupECH,
	}, nil
}

func (e *echDialer) DialTLSContext(ctx context.Context, network, address string) (net.Conn, error) {
	key, err := e.currentKey(ctx)
	if err != nil {
		return e.withoutECH(ctx, network, address, err)
	}
	conn, err := e.handshake(ctx, network, address, key)
	var rejected *tls.ECHRejectionError
	if errors.As(err, &rejected) && len(rejected.RetryConfigList) > 0 {
		e.setKey(rejected.RetryConfigList, echKeyMaxTTL)
		conn, err = e.handshake(ctx, network, address, rejected.RetryConfigList)
	}
	if err == nil {
		e.report("with ECH", nil)
		return conn, nil
	}
	if errors.As(err, &rejected) {
		err = errors.New("the relay does not take ECH")
	}
	if ctx.Err() != nil {
		return nil, err
	}
	return e.withoutECH(ctx, network, address, fmt.Errorf("ECH handshake: %w", err))
}

func (e *echDialer) handshake(ctx context.Context, network, address string, key []byte) (*tls.Conn, error) {
	raw, err := e.dial(ctx, network, address)
	if err != nil {
		return nil, err
	}
	cfg := &tls.Config{
		ServerName:                     e.host,
		MinVersion:                     tls.VersionTLS13,
		EncryptedClientHelloConfigList: key,
	}
	conn := tls.Client(raw, cfg)
	if err := conn.HandshakeContext(ctx); err != nil {
		_ = raw.Close()
		return nil, err
	}
	return conn, nil
}

func (e *echDialer) withoutECH(ctx context.Context, network, address string, why error) (net.Conn, error) {
	if e.require {
		e.report("refused", why)
		return nil, fmt.Errorf("no ECH (network.api_relay_ech is require): %w", why)
	}
	raw, err := e.dial(ctx, network, address)
	if err != nil {
		return nil, err
	}
	cfg := &tls.Config{ServerName: e.host, MinVersion: tls.VersionTLS12}
	conn := tls.Client(raw, cfg)
	if err := conn.HandshakeContext(ctx); err != nil {
		_ = raw.Close()
		return nil, err
	}
	e.report("without ECH", why)
	return conn, nil
}

func (e *echDialer) currentKey(ctx context.Context) ([]byte, error) {
	if e.fixed != nil {
		e.mu.Lock()
		defer e.mu.Unlock()
		if e.key == nil {
			return e.fixed, nil
		}
		return e.key, nil
	}
	e.mu.Lock()
	if time.Now().Before(e.expires) {
		key, err := e.key, e.keyErr
		e.mu.Unlock()
		return key, err
	}
	e.mu.Unlock()

	key, ttl, err := e.lookup(ctx, e.keyName)
	e.mu.Lock()
	defer e.mu.Unlock()
	if err != nil {
		if ctx.Err() == nil || errors.Is(err, context.DeadlineExceeded) {
			wait := echKeyRetry
			if errors.Is(err, resolver.ErrNoECH) {
				wait = echKeyMaxTTL
			}
			e.key, e.keyErr, e.expires = nil, err, time.Now().Add(wait)
		}
		return nil, err
	}
	e.key, e.keyErr, e.expires = key, nil, time.Now().Add(min(echKeyMaxTTL, max(echKeyMinTTL, ttl)))
	return key, nil
}

func (e *echDialer) setKey(key []byte, ttl time.Duration) {
	e.mu.Lock()
	e.key, e.keyErr, e.expires = key, nil, time.Now().Add(ttl)
	e.mu.Unlock()
}

func (e *echDialer) report(how string, why error) {
	e.mu.Lock()
	changed := e.reported != how
	e.reported = how
	e.mu.Unlock()
	if !changed {
		return
	}
	switch how {
	case "with ECH":
		logx.Info("API relay %s reached with ECH (its name is hidden)", e.host)
	default:
		logx.Warn("API relay %s %s err=%s", e.host, how, logx.Err(why))
	}
}
