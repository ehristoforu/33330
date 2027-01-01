package proxy

import (
	"context"
	"fmt"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

func (c *Controller) RunRenewalLoop() {
	if c.warpOnly {
		return // no pass to renew
	}
	for {
		if c.isClosed() {
			return
		}
		expiry := c.currentExpiry()
		sleep := c.nextRenewalDelay()
		logx.Debug("proxy pass renewal scheduled next_expiry=%s delay=%s", expiry.Format(time.RFC3339), sleep)
		if !c.sleepUntil(time.Now().Round(0).Add(sleep)) {
			return
		}
		logx.Debug("proxy pass renewal starting")
		err, timedOut, late := c.renewWithDeadline(PassRenewTimeout)
		if timedOut {
			err = fmt.Errorf("proxy pass renewal timed out after %s: %w", PassRenewTimeout, context.DeadlineExceeded)
			// The worker's context is cancelled, so it normally returns at
			// once; its result then counts (a late success is a success).
			// One that does not return holds renewMu, so no new renewal
			// starts until it does. The process keeps running: on Android it
			// carries the phone's VPN, on a desktop the system proxy points
			// at it, and the session serves until its pass expires.
			select {
			case result := <-late:
				err = lateRenewalResult(result, err)
			case <-time.After(proxyPassRenewAbandonGrace):
				c.recordRenewalOutcome(err, time.Now().Add(proxyPassRetryDelay))
				c.writeStatus("renewal_failed")
				logx.Error("proxy pass renewal is stuck after timing out; the next one starts when it returns")
				select {
				case result := <-late:
					logx.Info("the stuck proxy pass renewal returned")
					err = lateRenewalResult(result, err)
				case <-c.done:
					return
				}
			case <-c.done:
				return
			}
		}
		if err == nil {
			continue
		}
		if c.isClosed() {
			return
		}
		now := time.Now()
		retry := RenewalRetryDelay(err, now)
		c.recordRenewalOutcome(err, now.Add(retry))
		logx.Warn("proxy pass renewal failed code=%s retry_in=%s err=%s", renewalFailureCode(err), retry, logx.Err(err))
		if hint := GuardianFailureHint(err); hint != "" {
			logx.Warn("%s", hint)
		}
		c.disableExpiredSession(now)
		c.writeStatus("renewal_failed")
		if !c.sleepOrDone(retry) {
			return
		}
	}
}

// renewWithTimeout runs one renewal whose context is cancelled after
// timeout. It reports timedOut when the deadline passed first; the worker
// then observes the cancellation and unwinds in the background.
func (c *Controller) renewWithTimeout(timeout time.Duration) (error, bool) {
	err, timedOut, _ := c.renewWithDeadline(timeout)
	return err, timedOut
}

// renewWithDeadline is renewWithTimeout that also hands back, when the
// deadline passed first, the channel on which the cancelled worker's own
// result arrives once it unwinds.
func (c *Controller) renewWithDeadline(timeout time.Duration) (error, bool, <-chan error) {
	if timeout <= 0 {
		return c.renew(context.Background()), false, nil
	}

	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	resultCh := make(chan error, 1)
	go func() {
		resultCh <- c.renew(ctx)
	}()

	timer := time.NewTimer(timeout)
	defer timer.Stop()

	select {
	case err := <-resultCh:
		cancel()
		return err, false, nil
	case <-timer.C:
		cancel()
		return nil, true, resultCh
	case <-c.done:
		cancel()
		return nil, false, nil
	}
}

// lateRenewalResult is what a renewal that returned after its deadline
// counts as: nil when it succeeded after all, else the timeout with the
// worker's own error.
func lateRenewalResult(result, timeout error) error {
	if result == nil {
		return nil
	}
	return fmt.Errorf("%w (then: %w)", timeout, result)
}

// wallCheckInterval bounds how long sleepUntil waits between looks at the
// wall clock.
const wallCheckInterval = 15 * time.Second

// sleepUntil waits until the wall clock reaches at (it must carry no
// monotonic reading) or the controller closes. A phone's suspended sleep
// does not advance Go's timers, but a pass expires by the wall clock: one
// long timer would fire after the pass expired, so the wait looks at the
// clock at least every wallCheckInterval and notices a wake-up quickly.
func (c *Controller) sleepUntil(at time.Time) bool {
	for {
		d := time.Until(at)
		if d <= 0 {
			return c.sleepOrDone(0)
		}
		if !c.sleepOrDone(min(d, wallCheckInterval)) {
			return false
		}
	}
}

func (c *Controller) sleepOrDone(d time.Duration) bool {
	if d <= 0 {
		select {
		case <-c.done:
			return false
		default:
			return true
		}
	}

	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-timer.C:
		return true
	case <-c.done:
		return false
	}
}

func (c *Controller) nextRenewalDelay() time.Duration {
	expiry := c.currentExpiry()
	if expiry.IsZero() {
		return proxyPassRetryDelay
	}
	renewAt := expiry.Add(-proxyPassRenewLead)
	delay := time.Until(renewAt)
	if delay < 0 {
		delay = 0
	}
	c.mu.Lock()
	lastRenewal := c.lastRenewalAt
	c.mu.Unlock()
	if !lastRenewal.IsZero() {
		if floor := minRenewalInterval - time.Since(lastRenewal); floor > delay {
			delay = floor
		}
	}
	return delay
}
