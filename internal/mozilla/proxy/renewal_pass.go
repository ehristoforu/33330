package proxy

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

func (c *Controller) renewLocked(ctx context.Context) error {
	_, pass, err := c.acquireUsablePass(ctx)
	if err != nil {
		return err
	}
	return c.adoptPass(pass)
}

// acquireUsablePass returns an auth and a proxy pass whose monthly quota is
// not yet exhausted. With an account pool, the pool picks the account and
// fails over between accounts. Without one (single fixed auth, as in tests),
// a Guardian rejection is recovered from by refreshing the OAuth token
// (HTTP 401) or activating the account (HTTP 403).
func (c *Controller) acquireUsablePass(ctx context.Context) (*runtimeAuth, *guardian.ProxyPassInfo, error) {
	ctx, closeTunnel := c.withRenewalTunnel(ctx)
	defer closeTunnel()
	if c.accounts != nil {
		auth, pass, err := c.accounts.AcquirePass(ctx, c.guardian)
		if err != nil {
			return nil, nil, err
		}
		c.mu.Lock()
		c.auth = auth
		c.mu.Unlock()
		c.setUsage(pass.Usage)
		return auth, pass, nil
	}
	auth, err := c.ensureOAuthToken(ctx)
	if err != nil {
		return nil, nil, err
	}
	setAuth := func(refreshed *runtimeAuth) {
		c.mu.Lock()
		c.auth = refreshed
		c.mu.Unlock()
	}
	pass, err := fetchProxyPassCtx(ctx, c.guardian, auth.Token.AccessToken)
	if errors.Is(err, guardian.ErrTokenInvalid) {
		auth, pass, err = recoverGuardianRejection(ctx, c.guardian, auth, err, setAuth)
	}
	if err != nil {
		c.setUsage(guardian.UsageFromError(err))
		return nil, nil, err
	}
	c.setUsage(pass.Usage)
	if isQuotaExhausted(pass) {
		return nil, nil, &passQuotaError{usage: pass.Usage}
	}
	return auth, pass, nil
}

// adoptPass applies pass to the current session: when the session supports
// in-place token updates the session is retained, otherwise a fresh session
// pool is built and swapped in while active tunnels drain gracefully.
func (c *Controller) adoptPass(pass *guardian.ProxyPassInfo) error {
	LogPassTimeCorrection(pass)
	c.setUsage(pass.Usage)

	if err := c.updateCurrentSessionToken(pass.RawToken, pass.ExpiresAt()); err == nil {
		c.recordRenewalOutcome(nil, time.Time{})
		c.writeStatus("token_updated")
		// Every few minutes while connected: only a failure (Warn) says
		// something a log reader needs.
		logx.Debug("proxy pass renewed successfully next_expiry=%s session=retained", pass.ExpiresAt().Format(time.RFC3339))
		return nil
	} else {
		logx.Debug("existing upstream session cannot accept renewed proxy pass; rebuilding err=%s", logx.Err(err))
	}

	session, err := c.dialSession(pass.RawToken)
	if err != nil {
		return err
	}

	c.recordRenewalOutcome(nil, time.Time{})
	if !c.swapSession(session, pass.RawToken, pass.ExpiresAt()) {
		return ErrNoUsableSession
	}
	logx.Info("proxy pass renewed successfully next_expiry=%s", pass.ExpiresAt().Format(time.RFC3339))
	return nil
}

// RunQuotaMonitorLoop reads the quota when heavy traffic brings the active
// account near its switch point (noteTraffic), so the next account takes
// over without waiting for the pass renewal, which reads it otherwise.
func (c *Controller) RunQuotaMonitorLoop() {
	if c.warpOnly {
		return // no quota
	}
	for {
		select {
		case <-c.done:
			return
		case <-c.quotaCheckNow:
			logx.Debug("tunnel traffic reached the usage probe size; checking quota early")
			c.checkQuota()
		}
	}
}

// checkQuota reads the quota with a HEAD request, as Firefox does, so no
// pass is minted while quota remains. Only an exhausted quota or the switch
// threshold with an account pool falls through to pass acquisition, which
// rotates the account; when no other account supplies a pass, the account
// set aside goes on with its current pass.
func (c *Controller) checkQuota() {
	c.renewMu.Lock()
	defer c.renewMu.Unlock()

	c.trafficSinceCheck.Store(0)
	ctx, cancel := context.WithTimeout(context.Background(), PassRenewTimeout)
	defer cancel()
	ctx, closeTunnel := c.withRenewalTunnel(ctx)
	defer closeTunnel()

	auth, err := c.ensureOAuthToken(ctx)
	if err != nil {
		logx.Warn("quota check failed: %s", logx.Err(err))
		return
	}
	usageCtx, usageCancel := context.WithTimeout(ctx, APIRequestTimeout)
	usage, err := guardian.FetchProxyUsage(usageCtx, c.guardian, auth.Token.AccessToken)
	usageCancel()
	if errors.Is(err, guardian.ErrTokenInvalid) && !errors.Is(err, guardian.ErrNotEntitled) {
		// Guardian refused the access token: renew now, which refreshes
		// it and signs in again when Mozilla refuses the refresh token,
		// rather than at the next scheduled renewal.
		logx.Warn("Guardian refused the access token in the quota check; renewing now err=%s", logx.Err(err))
		if err := c.renewLocked(ctx); err != nil {
			now := time.Now()
			c.recordRenewalOutcome(err, now.Add(RenewalRetryDelay(err, now)))
			c.writeStatus("renewal_failed")
			logx.Warn("renewal after the quota check failed: %s", logx.Err(err))
		}
		return
	}
	if err != nil {
		logx.Warn("quota check failed: %s", logx.Err(err))
		return
	}
	c.setUsage(usage)
	handOver := usage.Exhausted()
	// setAside is the active account this check takes out of rotation.
	var setAside accounts.Account
	if c.accounts != nil {
		if acc, reached := c.accounts.observeActiveUsage(usage); reached {
			handOver, setAside = true, acc
			logx.Info("active account reached the switch threshold; switching account=%s", logx.Email(acc.Name()))
		}
	}
	c.writeStatus("quota_checked")
	if !handOver {
		return
	}
	if c.accounts == nil {
		logx.Warn("monthly proxy quota exhausted; new tunnels fail once the current proxy pass expires quota_reset=%s", usage.Reset.Format(time.RFC3339))
		return
	}

	_, pass, err := c.acquireUsablePass(ctx)
	if err != nil {
		logx.Warn("quota check failed: %s", logx.Err(err))
		if setAside.ID != "" {
			c.accounts.resumeAfterQuotaCheck(setAside, err)
		}
		return
	}

	c.mu.Lock()
	unchanged := c.current != nil && c.current.rawToken == pass.RawToken
	c.mu.Unlock()
	if unchanged {
		return
	}
	if err := c.adoptPass(pass); err != nil {
		logx.Warn("quota check: could not rebuild proxy sessions: %s", logx.Err(err))
		return
	}
	logx.Info("proxy sessions refreshed after token rotation")
}

func (c *Controller) ensureOAuthToken(ctx context.Context) (*runtimeAuth, error) {
	c.mu.Lock()
	auth := c.auth
	c.mu.Unlock()

	now := time.Now()
	if auth != nil && auth.accessTokenValid(now) {
		return auth, nil
	}
	if auth == nil || auth.Token == nil || auth.Token.RefreshToken == "" {
		return nil, fmt.Errorf("no refresh token available for background renewal")
	}

	logx.Info("refreshing OAuth token")
	refreshed, err := refreshRuntimeAuth(ctx, auth)
	if err != nil {
		return nil, err
	}

	c.mu.Lock()
	c.auth = refreshed
	c.mu.Unlock()
	logx.Info("OAuth token refreshed")
	return refreshed, nil
}

// SwitchAccountNow obtains a pass from the account the account pool now
// prefers (after a manual activation, removal, or disable) and applies it to
// the current upstream session without waiting for the next renewal.
func (c *Controller) SwitchAccountNow() error {
	c.renewMu.Lock()
	defer c.renewMu.Unlock()
	ctx, cancel := context.WithTimeout(context.Background(), PassRenewTimeout)
	defer cancel()
	_, pass, err := c.acquireUsablePass(ctx)
	if err != nil {
		now := time.Now()
		c.recordRenewalOutcome(err, now.Add(RenewalRetryDelay(err, now)))
		c.writeStatus("renewal_failed")
		return err
	}
	return c.adoptPass(pass)
}
