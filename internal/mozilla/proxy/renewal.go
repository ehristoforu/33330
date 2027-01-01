package proxy

import (
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/fxa"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
)

const (
	proxyPassRenewLead  = 2 * time.Minute
	proxyPassRetryDelay = 30 * time.Second
	PassRenewTimeout    = 2 * time.Minute

	// proxyPassRenewAbandonGrace is how long a timed-out, cancelled renewal
	// may take to unwind before the loop reports it as stuck (it then waits
	// for it; the process keeps running).
	proxyPassRenewAbandonGrace = 30 * time.Second

	// minRenewalInterval spaces successful renewals, so a pass that is
	// already due for renewal when it arrives cannot cause a tight loop.
	minRenewalInterval = 10 * time.Second

	// usageProbeBytes is the tunnel traffic after which the quota is read
	// before the next pass renewal (whose answer carries it too), while the
	// account is within quotaProbeMargin of its switch point.
	usageProbeBytes = 512 << 20

	// quotaProbeMargin is how close to its switch point (nearSwitch: the
	// switch threshold, with an account pool) the active account's usage,
	// as last read plus the tunnel traffic since then, must come for
	// traffic to read its quota early; farther away, the pass renewals'
	// quota is enough, as in Firefox, which reads it only with its passes.
	quotaProbeMargin = 5 << 30

	// wakeRetryFirst and wakeRetryMax bound WakeRetryDelay's growing wait.
	wakeRetryFirst = 10 * time.Second
	wakeRetryMax   = 2 * time.Minute
)

// Rebuilds that tunnel failures trigger arrive per client request, so they
// are spaced: the n-th rebuild of a kind in a row (no tunnel opened in
// between) waits the n-th step after the one before (the last step from
// then on). A redial only opens a connection to the proxy server; a new
// pass is a Guardian request, which Firefox makes only when a pass expires,
// so those wait longer and never come closer than 10 s; no wait is longer
// than 2 minutes, which a user still waits out.
var (
	redialSteps  = []time.Duration{0, 10 * time.Second, 30 * time.Second, time.Minute}
	newPassSteps = []time.Duration{10 * time.Second, 10 * time.Second, 30 * time.Second, time.Minute, 2 * time.Minute}
)

var errRebuildCoolingDown = errors.New("upstream session rebuild is cooling down")

// ErrNoNetwork: the device reported that no network is connected.
var ErrNoNetwork = &net.OpError{Op: "dial", Err: &os.SyscallError{Syscall: "connect", Err: noNetworkErrnos[0]}}

// rebuildBackoff spaces the rebuilds of one kind.
type rebuildBackoff struct {
	// streak counts the rebuilds since a tunnel last opened.
	streak atomic.Int32
	// Guarded by renewMu: the last rebuild, its error, and what caused it.
	lastAt    time.Time
	lastErr   error
	lastCause error
}

// wait is how long the next rebuild must wait with steps, or <= 0.
func (b *rebuildBackoff) wait(steps []time.Duration, now time.Time) time.Duration {
	if b.lastAt.IsZero() {
		return 0
	}
	n := int(b.streak.Load())
	return steps[min(n, len(steps)-1)] - now.Sub(b.lastAt)
}

func (b *rebuildBackoff) record(now time.Time, cause, err error) {
	// A rebuild that failed because this device had no network reached
	// nothing at Mozilla: it must not make the next one wait, or a phone
	// whose data was off for a moment would wait minutes once it is back.
	if err != nil && FailureCode(err) == FailureNoNetwork {
		return
	}
	b.streak.Add(1)
	b.lastAt, b.lastErr, b.lastCause = now, err, cause
}

// coolingDown is the error while the next rebuild waits; it carries why
// the last one failed, or what caused it.
func (b *rebuildBackoff) coolingDown(wait time.Duration) error {
	why := b.lastErr
	if why == nil {
		why = b.lastCause
	}
	return fmt.Errorf("%w for %s: %w", errRebuildCoolingDown, wait.Round(time.Second), why)
}

// reset forgets the rebuilds so far (renewMu is held).
func (b *rebuildBackoff) reset() {
	b.streak.Store(0)
	b.lastAt, b.lastErr, b.lastCause = time.Time{}, nil, nil
}

// opened resets the streak: a tunnel opened.
func (b *rebuildBackoff) opened() {
	if b.streak.Load() != 0 {
		b.streak.Store(0)
	}
}

// recordRenewalOutcome stores the result of a renewal attempt for the status
// file. A nil err clears the failure fields.
func (c *Controller) recordRenewalOutcome(err error, retryAt time.Time) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if err == nil {
		c.lastError = ""
		c.lastRenewalErr = nil
		c.nextAttemptAt = time.Time{}
		c.lastRenewalAt = time.Now()
		return
	}
	c.lastError = renewalFailureCode(err)
	c.lastRenewalErr = err
	c.nextAttemptAt = retryAt
}

// setUsage records a new quota reading of the active account; the tunnel
// traffic that nearSwitch adds to it starts again from zero.
func (c *Controller) setUsage(usage *guardian.ProxyUsage) {
	if usage == nil {
		return
	}
	c.mu.Lock()
	c.usage = usage
	c.trafficSinceReading.Store(0)
	c.mu.Unlock()
}

// renewalFailureCode maps a renewal error to a stable status-file code.
func renewalFailureCode(err error) string {
	switch {
	case errors.Is(err, fxa.ErrReauthRequired):
		return "reauth_required"
	case errors.Is(err, guardian.ErrRegionUnavailable):
		return "region_unavailable"
	case errors.Is(err, accounts.ErrNoUsableAccount):
		return "no_usable_account"
	case errors.Is(err, guardian.ErrQuotaExceeded):
		return "quota_exhausted"
	case errors.Is(err, guardian.ErrNotEntitled):
		return "not_entitled"
	case errors.Is(err, guardian.ErrTokenInvalid):
		return "token_rejected"
	case errors.Is(err, context.DeadlineExceeded):
		return "timeout"
	case errors.Is(err, guardian.ErrServer):
		return "guardian_server_error"
	}
	return "renewal_failed"
}

// RenewalRetryDelay decides when a failed renewal is attempted again.
// Failures that retrying cannot fix soon back off for a long time instead
// of polling Guardian every proxyPassRetryDelay; a spent quota waits for its
// announced reset.
func RenewalRetryDelay(err error, now time.Time) time.Duration {
	var noAccount *accounts.NoUsableAccountError
	if errors.As(err, &noAccount) {
		if noAccount.RetryAt.IsZero() {
			return terminalRenewalRetryDelay
		}
		return min(max(noAccount.RetryAt.Sub(now)+time.Second, proxyPassRetryDelay), maxQuotaResetWait)
	}
	switch {
	case errors.Is(err, guardian.ErrQuotaExceeded):
		if usage := quotaUsageFromError(err); usage != nil && usage.Reset.After(now) {
			return min(usage.Reset.Sub(now)+time.Minute, maxQuotaResetWait)
		}
		if retryAfter := guardian.RetryAfter(err); retryAfter > 0 {
			return min(max(retryAfter, proxyPassRetryDelay), maxQuotaResetWait)
		}
		return terminalRenewalRetryDelay
	case errors.Is(err, fxa.ErrReauthRequired),
		errors.Is(err, guardian.ErrRegionUnavailable),
		errors.Is(err, guardian.ErrNotEntitled):
		return terminalRenewalRetryDelay
	}
	if retryAfter := guardian.RetryAfter(err); retryAfter > proxyPassRetryDelay {
		return min(retryAfter, terminalRenewalRetryDelay)
	}
	return proxyPassRetryDelay
}

// WakeRetryDelay is how long client connections wait after the failures-th
// failed attempt in a row to connect a sleeping proxy to Guardian before
// they may cause another (a Guardian request each). It is RenewalRetryDelay
// for failures that retrying soon cannot fix (sign in again, a spent quota,
// a refused region, Retry-After); others wait 10 s, doubling with each
// failure up to 2 min.
func WakeRetryDelay(err error, failures int, now time.Time) time.Duration {
	if d := RenewalRetryDelay(err, now); d > proxyPassRetryDelay {
		return d
	}
	d := wakeRetryFirst
	for i := 1; i < failures && d < wakeRetryMax; i++ {
		d *= 2
	}
	return min(d, wakeRetryMax)
}

// LastingWakeFailure reports a failure whose WakeRetryDelay holds for
// connection tests too: retrying it before then cannot succeed.
func LastingWakeFailure(err error, now time.Time) bool {
	return RenewalRetryDelay(err, now) > proxyPassRetryDelay
}
