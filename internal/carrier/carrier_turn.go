package carrier

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
	"github.com/framecraft/framecraft/internal/provider"
	"github.com/framecraft/framecraft/internal/turn"
)

type turnChannel struct {
	client    *turn.Client
	peer      *net.UDPAddr
	wrap      *obfs.Session
	unwrap    *obfs.Session
	done      chan struct{}
	closeOnce sync.Once
}

func prepareTURN(ctx context.Context, p config.Profile, opt Options) (turn.Credentials, *net.UDPAddr, provider.Invite, error) {
	var creds turn.Credentials
	reg := opt.Providers
	if reg == nil {
		reg = provider.NewRegistry()
	}
	prov := p.Provider
	if p.AuthMode == "hashes" && prov == config.ProviderVK {
		prov = config.ProviderVKAnon
	}
	if p.AuthMode == "account" && prov == config.ProviderVKAnon {
		prov = config.ProviderVK
	}
	inv := provider.Invite{
		Raw:       p.Invite,
		Provider:  prov,
		VKToken:   p.VKAccessToken,
		MAXToken:  p.MAXToken,
		MAXGroup:  p.Invite,
		JitsiRoom: p.JitsiRoom,
		DeviceID:  opt.DeviceID,
		TurnURLs:  p.TurnURLs,
		TurnUser:  p.TurnUser,
		TurnPass:  p.TurnPass,
	}
	creds, err := reg.Credentials(ctx, inv)
	if err != nil {
		return creds, nil, inv, err
	}
	peer := &net.UDPAddr{IP: net.ParseIP(p.Server.Host), Port: PeerPort(p)}
	if peer.IP == nil {
		ips, err := net.DefaultResolver.LookupHost(ctx, p.Server.Host)
		if err != nil || len(ips) == 0 {
			return creds, nil, inv, fmt.Errorf("carrier: resolve peer: %w", err)
		}
		peer.IP = net.ParseIP(ips[0])
	}
	if len(creds.URLs) == 0 {
		return creds, nil, inv, errors.New("turn: no urls")
	}
	return creds, peer, inv, nil
}

func DialWorker(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	creds, peer, inv, err := prepareTURN(ctx, p, opt)
	if err != nil {
		return nil, err
	}
	return openTURNWorker(ctx, p, creds, peer, inv, 0)
}

func dialTURN(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	creds, peer, inv, err := prepareTURN(ctx, p, opt)
	if err != nil {
		return nil, err
	}
	first, err := openTURNWorker(ctx, p, creds, peer, inv, 5)
	if err != nil {
		return nil, err
	}
	n := PlannedWorkers(p)
	if p.Mode != config.ModeRaw || n <= 1 {
		return first, nil
	}
	wctx, cancel := context.WithCancel(ctx)
	m := newMultiChannel(first, n, cancel)
	go func() {
		for i := 1; i < n; i++ {
			if wctx.Err() != nil {
				return
			}
			time.Sleep(200 * time.Millisecond)
			c, err := openTURNWorker(wctx, p, creds, peer, inv, 0)
			if err != nil {
				continue
			}
			m.add(c)
		}
	}()
	return m, nil
}

func PlannedWorkers(p config.Profile) int {
	n := p.Workers
	if n < 1 {
		n = 1
	}
	if strings.EqualFold(p.AuthMode, "account") {
		hashes := len(splitInvites(p.Invite))
		if hashes < 1 {
			hashes = 1
		}
		if max := 4 * hashes; n > max {
			n = max
		}
	}
	if n > 32 {
		n = 32
	}
	return n
}

func splitInvites(s string) []string {
	return strings.FieldsFunc(s, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
	})
}

func openTURNWorker(ctx context.Context, p config.Profile, creds turn.Credentials, peer *net.UDPAddr, inv provider.Invite, quotaAttempts int) (*turnChannel, error) {
	for attempt := 0; ; attempt++ {
		tc, lastErr := allocateTURN(ctx, p, creds, peer, inv)
		if tc == nil {
			if !isQuotaErr(lastErr) || attempt >= quotaAttempts {
				return nil, lastErr
			}
			delay := time.Duration(1<<uint(attempt)) * 2 * time.Second
			fmt.Printf("STAGE|turn|quota|retry=%d|delay=%s\n", attempt+1, delay)
			select {
			case <-ctx.Done():
				return nil, ctx.Err()
			case <-time.After(delay):
			}
			continue
		}
		return finishTURNWorker(p, tc, peer)
	}
}

func isQuotaErr(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "quota") || strings.Contains(err.Error(), "486")
}

func allocateTURN(ctx context.Context, p config.Profile, creds turn.Credentials, peer *net.UDPAddr, inv provider.Invite) (*turn.Client, error) {
	transports := []string{p.Transport}
	if t := strings.ToLower(strings.TrimSpace(p.Transport)); t == "" || t == "udp" {
		transports = append(transports, "tcp")
	}
	var lastErr error
	for _, tr := range transports {
		for _, rawURL := range creds.URLs {
			single := creds
			single.URLs = []string{rawURL}
			c, err := turn.Dial(ctx, single, turn.Options{Transport: tr})
			if err != nil {
				lastErr = err
				continue
			}
			if err := c.Allocate(ctx); err != nil {
				c.Close()
				lastErr = err
				if isAuthFailure(err) {
					provider.VKInvalidate(inv)
				}
				continue
			}
			if err := c.Bind(ctx, peer); err != nil {
				c.Close()
				lastErr = err
				continue
			}
			return c, nil
		}
	}
	if lastErr == nil {
		lastErr = errors.New("turn: all endpoints failed")
	}
	return nil, lastErr
}

func finishTURNWorker(p config.Profile, tc *turn.Client, peer *net.UDPAddr) (*turnChannel, error) {
	w, r, err := newObfsPair(p)
	if err != nil {
		tc.Close()
		return nil, err
	}
	done := make(chan struct{})
	go func() {
		t := time.NewTicker(60 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-done:
				return
			case <-t.C:
				rCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
				if err := tc.Refresh(rCtx); err != nil {
					log.Printf("turn: refresh: %v", err)
				}
				cancel()
			}
		}
	}()
	return &turnChannel{client: tc, peer: peer, wrap: w, unwrap: r, done: done}, nil
}

func (t *turnChannel) Send(ctx context.Context, p []byte) error {
	b, err := t.wrap.Wrap(p)
	if err != nil {
		return err
	}
	return t.client.WriteTo(b, t.peer)
}

func (t *turnChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		p, err := t.client.ReadPacket(ctx)
		if err != nil {
			return nil, err
		}
		out, err := t.unwrap.Unwrap(p)
		if err != nil {
			if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
				continue
			}
			return nil, err
		}
		return out, nil
	}
}

func (t *turnChannel) Close() error {
	t.closeOnce.Do(func() {
		if t.done != nil {
			close(t.done)
		}
	})
	return t.client.Close()
}

func isAuthFailure(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "401") || strings.Contains(s, "unauthorized")
}
