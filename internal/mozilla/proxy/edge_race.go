package proxy

import (
	"context"
	"net"
	"net/netip"
	"slices"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/evasion"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

// withSpares runs attempt on the server's own address (at == "") and, when
// it does not answer, on each spare address too, the next one starting
// every spareStagger or as soon as one fails, all within ctx: the first
// that succeeds wins, and discard closes what the others still bring. A
// spare that answered before goes first; an own address that did not
// answer within ownAvoid goes after the found spares, before the last
// resort. The error is the own address's.
func withSpares[T any](ctx context.Context, proxyHost string, attempt func(ctx context.Context, at string) (T, error), discard func(T)) (T, error) {
	host, port, err := net.SplitHostPort(proxyHost)
	list := []netip.Addr(nil)
	if err == nil && resolver.UpstreamProxyFor(ctx) == "" {
		list = spareEdgesFor(host)
	}
	if len(list) == 0 {
		return attempt(ctx, "")
	}
	recommended := isRecommendedHost(host)
	key := strings.ToLower(host)
	spareAt := make([]string, len(list))
	for i, a := range list {
		spareAt[i] = net.JoinHostPort(a.String(), port)
	}
	var order []string
	switch w, ok := workingSpare(host); {
	case ownFailedRecently(host):
		// The own address did not answer a moment ago: after the spares
		// found here, before the last resort.
		k := len(list)
		lastResort := evasion.ServerAddresses().LastResort
		for i, a := range list {
			if i > 0 && slices.Contains(lastResort, a) {
				k = i
				break
			}
		}
		order = append(append(append(order, spareAt[:k]...), ""), spareAt[k:]...)
	case ok && list[0] == w:
		// The last spare that answered goes first; the own address after it.
		order = append(append(order, spareAt[0], ""), spareAt[1:]...)
	default:
		order = append([]string{""}, spareAt...)
	}

	type outcome struct {
		at     string
		result T
		err    error
	}
	raceCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	done := make(chan outcome, len(order))
	var zero T
	var firstErr, ownErr error
	started, finished := 0, 0
	start := func() {
		at := order[started]
		started++
		go func() {
			result, err := attempt(raceCtx, at)
			done <- outcome{at, result, err}
		}()
	}
	start()
	timer := time.NewTimer(spareStagger)
	defer timer.Stop()
	for finished < started {
		select {
		case <-timer.C:
			if started < len(order) {
				start()
				timer.Reset(spareStagger)
			}
			continue
		case o := <-done:
			finished++
			if o.err == nil {
				cancel()
				// The others that still succeed are closed.
				go func(left int) {
					for ; left > 0; left-- {
						if late := <-done; late.err == nil && discard != nil {
							discard(late.result)
						}
					}
				}(started - finished)
				if o.at == "" {
					ownFailed.Delete(key)
					if _, ok := workingSpares.LoadAndDelete(key); ok {
						logx.Info("Guardian server answers at its own address again proxy=%s", proxyHost)
					}
				} else if a := edgeAddrOf(o.at); a.IsValid() {
					// Said once when the spares take over; which spare
					// answers first changes from one connection to the next.
					switch w, ok := workingSpare(host); {
					case !ok:
						logx.Info("Guardian server does not answer at its own address; using a spare one proxy=%s edge=%s", proxyHost, a)
					case w != a:
						logx.Debug("Guardian server answered at another spare address proxy=%s edge=%s", proxyHost, a)
					}
					workingSpares.Store(key, a)
				}
				return o.result, nil
			}
			if firstErr == nil {
				firstErr = o.err
			}
			if o.at == "" {
				ownErr = o.err
				if raceCtx.Err() == nil {
					ownFailed.Store(key, time.Now())
				}
				if recommended {
					spareNeeded(false)
				}
			} else if w, ok := workingSpare(host); ok && w == edgeAddrOf(o.at) {
				workingSpares.Delete(key)
			}
			if started < len(order) && ctx.Err() == nil {
				start()
				timer.Reset(spareStagger)
			}
		}
	}
	if ctx.Err() == nil && recommended {
		spareNeeded(true)
	}
	if ownErr != nil {
		return zero, ownErr
	}
	return zero, firstErr
}

// edgeAddrOf is the IP of a host:port address; invalid when there is none.
func edgeAddrOf(address string) netip.Addr {
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return netip.Addr{}
	}
	a, _ := netip.ParseAddr(host)
	return a
}
