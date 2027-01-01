package daemon

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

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
