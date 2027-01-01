package proxy

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/netstate"
)

func (c *Controller) renew(ctx context.Context) error {
	c.renewMu.Lock()
	defer c.renewMu.Unlock()
	if err := ctx.Err(); err != nil {
		return err
	}
	return c.renewLocked(ctx)
}

// rebuildNeedsPass reports whether the tunnel failure cause says Mozilla
// refused the pass (a CONNECT 401, 403, or 407) or there is no session, so
// only a new pass helps. Anything else (a dead connection, resets,
// timeouts, a run of 502s) is the connection's, and the current pass is
// redialed.
func rebuildNeedsPass(cause error) bool {
	if errors.Is(cause, errProxySessionUnhealthy) {
		return false
	}
	var connectErr *proxyConnectHTTPError
	return errors.As(cause, &connectErr) || errors.Is(cause, ErrNoUsableSession)
}

// rebuildSession replaces failedSession (nil: no session could be taken)
// after a tunnel failure caused by cause.
func (c *Controller) rebuildSession(failedSession *managedSession, cause error) error {
	// Another path may have replaced the session already (Reconnect, a
	// renewal): no need to wait for renewMu, which a renewal holds for a
	// while, to find that out.
	if c.hasUsableSessionOtherThan(failedSession, time.Now()) {
		return nil
	}
	// The phone has no network: nothing to rebuild over. Asking Guardian
	// would only fail, retrying for seconds, and finish once the network is
	// back, in a race with the new network's Reconnect.
	if netstate.ReportedDown() {
		return ErrNoNetwork
	}
	c.renewMu.Lock()
	defer c.renewMu.Unlock()

	// A closed controller fetches no pass and dials nothing.
	if c.isClosed() {
		return ErrNoUsableSession
	}
	if c.hasUsableSessionOtherThan(failedSession, time.Now()) {
		logx.Debug("skipping proxy session rebuild: another usable session is already active")
		return nil
	}
	newPass, err := c.replaceSessionLocked(failedSession, cause)
	if err != nil {
		return err
	}
	if newPass {
		var connectErr *proxyConnectHTTPError
		if errors.As(cause, &connectErr) {
			c.mu.Lock()
			if c.current != nil {
				c.current.afterRefusal = true
			}
			c.mu.Unlock()
		}
	}
	if c.OnSessionRebuilt != nil {
		go c.OnSessionRebuilt()
	}
	return nil
}

// replaceSessionLocked puts a new session in place of failed: a redial
// with the current pass while it has more than the renewal lead left,
// unless cause needs a new pass. It reports whether it fetched a new pass.
func (c *Controller) replaceSessionLocked(failed *managedSession, cause error) (bool, error) {
	if c.warpOnly {
		// No pass to renew, nor a wait: a new session at once.
		if token, expiresAt, ok := c.redialablePass(failed, time.Now()); ok {
			return false, c.redialLocked(token, expiresAt)
		}
		return false, nil
	}
	if c.refreshSession != nil {
		return rebuildNeedsPass(cause), c.refreshSession()
	}
	now := time.Now()
	if !rebuildNeedsPass(cause) {
		if token, expiresAt, ok := c.redialablePass(failed, now); ok {
			if wait := c.redialBackoff.wait(redialSteps, now); wait > 0 {
				return false, c.redialBackoff.coolingDown(wait)
			}
			// On a stand-in, a rebuild goes back to the location's own
			// server when its avoidance is over; the failure that brought
			// the rebuild was the stand-in's and is not counted against it.
			returned := c.returnToLocation()
			from := c.currentServer()
			err := c.redialLocked(token, expiresAt)
			c.redialBackoff.record(now, cause, err)
			if err == nil {
				logx.Info("upstream proxy session redialed with the current proxy pass")
				// A rebuild counts once against the server: a failed redial
				// counts (dialSession), else the session it replaced, when
				// that broke on the server. Past transportStrikes the next
				// transport, past serverFailoverStrikes the next server of
				// the location, replaces the new session too.
				if !returned && failed != nil && c.currentServer().Addr == from.Addr && c.failOver(from, cause) {
					nextErr := c.redialLocked(token, expiresAt)
					c.redialBackoff.record(now, cause, nextErr)
					if nextErr != nil {
						logx.Warn("opening a session with the next transport or server failed; the redialed session serves meanwhile err=%s", logx.Err(nextErr))
					}
				}
			}
			return false, err
		}
		// The pass is about to expire: a new one is due anyway.
	}

	if wait := c.passBackoff.wait(newPassSteps, now); wait > 0 {
		return true, c.passBackoff.coolingDown(wait)
	}
	// The renewal loop's wait after a failure holds here too: a spent
	// quota or an account that must sign in again does not change because
	// a client retries.
	c.mu.Lock()
	retryAt, renewalErr := c.nextAttemptAt, c.lastRenewalErr
	c.mu.Unlock()
	if renewalErr != nil && now.Before(retryAt) {
		return true, fmt.Errorf("%w for %s (the last proxy pass renewal failed): %w", errRebuildCoolingDown, retryAt.Sub(now).Round(time.Second), renewalErr)
	}
	ctx, cancel := context.WithTimeout(context.Background(), PassRenewTimeout)
	defer cancel()
	err := c.renewLocked(ctx)
	c.passBackoff.record(now, cause, err)
	return true, err
}

// redialablePass returns the newest pass (the current session's, else the
// failed one's) when it is valid for more than the renewal lead.
func (c *Controller) redialablePass(failed *managedSession, now time.Time) (string, time.Time, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	ms := c.current
	if ms == nil {
		ms = failed
	}
	if ms == nil || ms.rawToken == "" || ms.expiresAt.Sub(now) <= proxyPassRenewLead {
		return "", time.Time{}, false
	}
	return ms.rawToken, ms.expiresAt, true
}

// redialLocked opens a new session with token and makes it current, as
// Reconnect does; renewMu is held, so no renewal changes the pass
// meanwhile. Whether the pass was fetched after a refusal carries over.
func (c *Controller) redialLocked(token string, expiresAt time.Time) error {
	session, err := c.dialSession(token)
	if err != nil {
		return err
	}
	c.mu.Lock()
	afterRefusal := c.current != nil && c.current.afterRefusal
	c.mu.Unlock()
	if !c.swapSession(session, token, expiresAt) {
		return ErrNoUsableSession
	}
	c.mu.Lock()
	if c.current != nil {
		c.current.afterRefusal = afterRefusal
	}
	c.mu.Unlock()
	return nil
}

// dialSession opens a session with token to the current server; renewMu
// is held. A failure that is the server's counts against it (failOver),
// and when that moves the controller to another server of the location,
// the new server is dialed at once.
func (c *Controller) dialSession(token string) (proxySession, error) {
	from := c.currentServer()
	session, err := c.sessionFactory(token)
	if err == nil || !c.failOver(from, err) {
		return session, err
	}
	next := c.currentServer()
	session, err = c.sessionFactory(token)
	if err != nil {
		c.failOver(next, err)
		return nil, err
	}
	if next.Addr != from.Addr {
		logx.Info("upstream proxy session opened on the next server of the location proxy=%s", next.Addr)
	} else {
		logx.Info("upstream proxy session opened with %s proxy=%s", TransportName(c.Transport()), next.Addr)
	}
	return session, nil
}
