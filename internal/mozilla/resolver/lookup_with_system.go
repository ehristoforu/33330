package resolver

import (
	"context"
	"errors"
	"fmt"
	"net/netip"
	"slices"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/egress"
)

// lookupWithSystem takes the servers' answer, or the system's once they have
// had systemAfter (no wait while they are known to be failing). A block page
// from the system is used only when the servers fail: on a filtering network
// only they can give the real address.
func (r *Resolver) lookupWithSystem(ctx context.Context, host string) (Result, error) {
	type answer struct {
		result Result
		err    error
	}
	servers := make(chan answer, 1)
	go func() {
		// On its own time: though the system answers first, this still tells
		// whether the servers work, and caches their better answer.
		result, ttl, err := r.race(context.WithoutCancel(ctx), host)
		r.mu.Lock()
		if err != nil {
			r.serversFailed = time.Now()
		} else {
			r.serversFailed = time.Time{}
			r.cache[host] = cacheEntry{addrs: result.Addrs, source: result.Source, expires: time.Now().Add(clampTTL(ttl))}
		}
		r.mu.Unlock()
		servers <- answer{result, err}
	}()

	wait := systemAfter
	r.mu.Lock()
	if !r.serversFailed.IsZero() && time.Since(r.serversFailed) < serversDownFor {
		wait = 0
	}
	r.mu.Unlock()
	timer := time.NewTimer(wait)
	defer timer.Stop()

	system := make(chan answer, 1)
	asked := false
	askSystem := func() {
		if asked {
			return
		}
		asked = true
		go func() {
			result, err := r.system(ctx, host)
			result.Source = "system (fallback)"
			system <- answer{result, err}
		}()
	}
	var serversErr error
	var blockPage *Result
	systemDone := false
	for {
		select {
		case a := <-servers:
			servers = nil
			if a.err == nil {
				return a.result, nil
			}
			serversErr = a.err
			if blockPage != nil {
				return *blockPage, nil
			}
			if systemDone {
				return Result{}, serversErr
			}
			askSystem()
		case <-timer.C:
			askSystem()
		case a := <-system:
			systemDone = true
			if a.err != nil {
				if serversErr != nil {
					return Result{}, serversErr
				}
				continue
			}
			if !slices.ContainsFunc(a.result.Addrs, IsBlockPage) {
				r.remember(host, a.result, systemTTL)
				return a.result, nil
			}
			if serversErr != nil {
				return a.result, nil
			}
			blockPage = &a.result
		case <-ctx.Done():
			if serversErr != nil {
				return Result{}, serversErr
			}
			return Result{}, fmt.Errorf("resolving %s: %w", host, ctx.Err())
		}
	}
}

// race queries every server at once and returns the first answer.
func (r *Resolver) race(ctx context.Context, host string) (Result, time.Duration, error) {
	return r.raceWith(ctx, host, server.lookup)
}

// raceWith is race with the servers' lookup of one kind.
func (r *Resolver) raceWith(ctx context.Context, host string, lookup func(server, context.Context, string) ([]netip.Addr, time.Duration, error)) (Result, time.Duration, error) {
	ctx, cancel := context.WithTimeout(ctx, queryTimeout)
	defer cancel()
	type answer struct {
		addrs  []netip.Addr
		ttl    time.Duration
		source string
		err    error
	}
	answers := make(chan answer, len(r.servers))
	for _, s := range r.servers {
		go func(s server) {
			addrs, ttl, err := lookup(s, ctx, host)
			if err == nil && len(addrs) == 0 {
				err = fmt.Errorf("no addresses for %s", host)
			}
			answers <- answer{addrs, ttl, s.String(), err}
		}(s)
	}
	var errs serverErrors
	for range r.servers {
		a := <-answers
		if a.err == nil {
			return Result{Addrs: a.addrs, Source: a.source}, a.ttl, nil
		}
		errs = append(errs, fmt.Errorf("%s: %w", a.source, a.err))
	}
	return Result{}, 0, fmt.Errorf("resolving %s failed: %w", host, errs)
}

// serverErrors are every server's failure, kept as errors so that callers
// can still tell why (proxy.FailureCode: no route is "no network").
type serverErrors []error

func (e serverErrors) Error() string {
	texts := make([]string, len(e))
	for i, err := range e {
		texts[i] = err.Error()
	}
	return strings.Join(texts, "; ")
}

func (e serverErrors) Unwrap() []error { return e }

// ErrServersOnly matches (errors.Is) a lookup that every configured server
// failed while the system's DNS is not to be used (dns.fallback_to_system
// off): the one case a change in the settings can fix.
var ErrServersOnly = errors.New("the DNS servers did not answer and the system's DNS is not used")

// serversOnlyError marks err as ErrServersOnly; its text stays err's.
type serversOnlyError struct{ error }

func (e serversOnlyError) Unwrap() error { return e.error }

func (e serversOnlyError) Is(target error) bool { return target == ErrServersOnly }

func clampTTL(ttl time.Duration) time.Duration {
	if ttl <= 0 {
		return defaultTTL
	}
	return min(maxCacheTTL, max(minCacheTTL, ttl))
}

func systemLookup(ctx context.Context, host string) (Result, error) {
	addrs, err := egress.LookupNetIP(ctx, host)
	if err != nil {
		return Result{}, err
	}
	for i := range addrs {
		addrs[i] = addrs[i].Unmap()
	}
	return Result{Addrs: addrs, Source: "system"}, nil
}
