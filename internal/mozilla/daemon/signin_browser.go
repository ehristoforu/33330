package daemon

import (
	"context"
	"errors"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/fxa"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// FxA errnos answered for a session whose sign-in is not confirmed yet:
// unverified account and unverified session.
const (
	fxaErrnoUnverifiedAccount = 104
	fxaErrnoUnverifiedSession = 138
)

// runBrowser finishes a browser sign-in ([signInRegistry.startBrowser]).
func (s *signIn) runBrowser(ctx context.Context, d *Daemon, email, sessionToken string) {
	defer s.cancel()
	accountID, err := s.browserSignIn(ctx, d, email, sessionToken)
	s.finish(email, accountID, err)
}

// browserConfirmPoll is how often a browser sign-in asks FxA whether its
// session is confirmed yet; tests shorten it.
var browserConfirmPoll = 3 * time.Second

// waitSessionConfirmed waits until FxA reports the session confirmed. The
// app hands the session over as soon as the page has one, which is before
// any code the sign-in asks for (by email, or from an authenticator) is
// entered there; the page stays open for it meanwhile. A failure to ask is
// asked again; FxA refusing the session (it ended, or the page started
// another sign-in) ends the wait, as does the sign-in's own time limit or
// the app cancelling it (the page closed).
func (s *signIn) waitSessionConfirmed(ctx context.Context, sessionToken string) error {
	told := false
	for {
		verified, err := fxa.SessionVerified(ctx, sessionToken)
		switch {
		case err == nil && verified:
			return nil
		case fxa.Errno(err) != 0:
			return err
		case err != nil:
			logx.Debug("asking whether the browser sign-in is confirmed failed; asking again err=%s", logx.Err(err))
		case !told:
			told = true
			s.set(stepWorking, "Waiting for the sign-in to be confirmed in the browser", signInProblem{}, "")
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(browserConfirmPoll):
		}
	}
}

func (s *signIn) browserSignIn(ctx context.Context, d *Daemon, email, sessionToken string) (string, error) {
	s.set(stepWorking, "Checking the sign-in", signInProblem{}, "")
	if err := s.waitSessionConfirmed(ctx, sessionToken); err != nil {
		switch {
		case errors.Is(err, context.Canceled):
			return "", errSignInCancelled
		case errors.Is(err, context.DeadlineExceeded):
			return "", errSignInTimedOut
		}
		return "", err
	}
	s.set(stepWorking, "Getting the account token", signInProblem{}, "")
	var token *fxa.TokenResponse
	var err error
	// The token grant can see the confirmation a moment after the status
	// does: an unverified answer is retried for a while.
	for attempt := 0; ; attempt++ {
		token, err = fxa.OAuthToken(ctx, sessionToken)
		errno := fxa.Errno(err)
		if err == nil || attempt >= 9 ||
			(errno != fxaErrnoUnverifiedAccount && errno != fxaErrnoUnverifiedSession) {
			break
		}
		select {
		case <-ctx.Done():
			err = ctx.Err()
		case <-time.After(3 * time.Second):
			continue
		}
		break
	}
	if errors.Is(err, context.Canceled) {
		return "", errSignInCancelled
	}
	if err != nil {
		return "", err
	}
	s.mu.Lock()
	s.view.PasswordAccepted = true
	s.mu.Unlock()
	// The sign-in session is not needed once the tokens exist; left alive
	// it shows as "unknown" in the account's connected services.
	if err := fxa.DestroySession(ctx, sessionToken); err != nil {
		logx.Warn("ending the sign-in session failed email=%s err=%s", logx.Email(email), logx.Err(err))
	}
	acc, err := d.addSignedInAccount(email, "", token)
	if err != nil {
		return "", err
	}
	return acc.ID, nil
}
