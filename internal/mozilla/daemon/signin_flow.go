package daemon

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/fxa"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

func (s *signIn) signIn(ctx context.Context, d *Daemon, email, password string) (string, error) {
	ctx = fxa.WithCaptchaSolver(ctx, func(ctx context.Context, image string) (string, error) {
		return s.ask(ctx, stepCaptcha, "Guardian account asks for a CAPTCHA. Type the characters shown.", signInProblem{}, image)
	})

	resp, err := fxa.Login(ctx, email, password)
	// Typed in another letter case than the account's: its own spelling from
	// here on (the unblock code, the messages, the stored account).
	email = fxa.SignedInEmail(email, resp, err)
	var problem signInProblem
	for attempt := 0; fxa.Errno(err) == fxa.ErrnoRequestBlocked && attempt < maxCodeAttempts; attempt++ {
		if attempt == 0 {
			if sendErr := fxa.SendUnblockCode(ctx, email); sendErr != nil {
				return "", sendErr
			}
		} else {
			problem = signInProblem{signInUnblockRejected, "That unblock code was not accepted. Check it against the latest email from Guardian and try again."}
		}
		code, askErr := s.ask(ctx, stepUnblockCode, fmt.Sprintf("Guardian account blocked this sign-in as unusual and emailed an unblock code to %s. Enter it.", email), problem, "")
		if askErr != nil {
			return "", askErr
		}
		resp, err = fxa.LoginWithUnblockCode(ctx, email, password, code)
		email = fxa.SignedInEmail(email, resp, err)
	}
	if err != nil {
		return "", err
	}
	s.mu.Lock()
	s.view.PasswordAccepted = true
	s.mu.Unlock()

	if !resp.Verified {
		if err := s.verify(ctx, email, resp); err != nil {
			return "", err
		}
	}

	s.set(stepWorking, "Getting the account token", signInProblem{}, "")
	token, err := fxa.OAuthTokenDirect(ctx, resp.SessionToken)
	if err != nil {
		if errors.Is(err, fxa.ErrChallengeBlocked) {
			return "", fmt.Errorf("%w: %w", errSignInTokenBlocked, err)
		}
		return "", err
	}
	// The sign-in session is not needed once the tokens exist; left alive
	// it shows as "unknown" in the account's connected services.
	if err := fxa.DestroySession(ctx, resp.SessionToken); err != nil {
		logx.Warn("ending the sign-in session failed email=%s err=%s", logx.Email(email), logx.Err(err))
	}
	acc, err := d.addSignedInAccount(email, password, token)
	if err != nil {
		return "", err
	}
	return acc.ID, nil
}

// verify completes the sign-in confirmation FxA asks for.
func (s *signIn) verify(ctx context.Context, email string, resp *fxa.LoginResponse) error {
	if resp.VerificationMethod == "email" {
		if _, err := s.ask(ctx, stepEmailLink, fmt.Sprintf("Open the confirmation link sent to %s, then continue.", email), signInProblem{}, ""); err != nil {
			return err
		}
		return nil
	}
	step, message, verifyCode := stepEmailCode, fmt.Sprintf("Enter the verification code sent to %s.", email), fxa.VerifySession
	if resp.VerificationMethod == "totp-2fa" {
		step, message, verifyCode = stepTOTP, "Enter the code from your authenticator app.", fxa.VerifyTOTP
	}
	var problem signInProblem
	for rejected := 0; rejected < maxCodeAttempts; {
		code, err := s.ask(ctx, step, message, problem, "")
		if err != nil {
			return err
		}
		err = verifyCode(ctx, resp.SessionToken, strings.TrimSpace(code))
		switch ctx.Err() {
		case context.Canceled:
			return errSignInCancelled
		case context.DeadlineExceeded:
			return errSignInTimedOut
		}
		if err == nil {
			return nil
		}
		if wrong := codeProblem(err, step == stepTOTP); wrong.code != "" {
			rejected++
			problem = wrong
			continue
		}

		// Keep the same FxA session for another submission after a temporary
		// failure. The sign-in deadline still applies while waiting for input.
		failure := signInFailure(err)
		status := fxa.HTTPStatus(err)
		switch {
		case failure.code == signInBlocked:
			problem = signInProblem{signInBlocked, "Guardian's security check blocked code verification. Try again."}
		case failure.code == signInNetwork, failure.code == signInDNS:
			problem = failure
		case failure.code == signInThrottled:
			return err
		case status >= 500 && status < 600:
			problem = signInProblem{"", "Guardian could not verify the code right now. Try again."}
		case fxa.Errno(err) == 107: // invalid input format
			problem = signInProblem{"", "Enter only the digits of the verification code and try again."}
		default:
			return err
		}
	}
	return errTooManyCodes
}

// codeProblem identifies a rejected verification code and explains it.
func codeProblem(err error, totp bool) signInProblem {
	if !errors.Is(err, fxa.ErrTOTPRejected) {
		switch fxa.Errno(err) {
		case 105, 152, 183: // invalid verification code, invalid TOTP code, invalid or expired confirmation code
		default:
			return signInProblem{}
		}
	}
	if totp {
		return signInProblem{signInWrongTOTP, "Wrong code. Enter the code the authenticator app shows now."}
	}
	return signInProblem{signInWrongCode, "Wrong or expired code. Use the code from the latest email from Guardian; an older code stops working when a new one is sent."}
}

// signInFailure explains why a sign-in failed.
func signInFailure(err error) signInProblem {
	switch fxa.Errno(err) {
	case 102:
		return signInProblem{signInNoAccount, "No Guardian account exists for this email."}
	case 103:
		return signInProblem{signInWrongPassword, "Incorrect password."}
	case 114:
		return signInProblem{signInThrottled, "Too many attempts. Wait a while and try again."}
	case 210: // UNABLE_TO_LOGIN_NO_PASSWORD_SET: made with Google or Apple sign-in
		return signInProblem{signInNoPassword, "This account has no password: it was made with Google or Apple sign-in. Set one on accounts.firefox.com (Forgot password), then sign in with it."}
	case 127:
		return signInProblem{signInUnblockRejected, "The unblock code was not accepted."}
	}
	switch {
	case errors.Is(err, errTooManyCodes):
		return signInProblem{signInTooManyCodes, "Too many wrong codes. Start the sign-in again."}
	case errors.Is(err, errSignInTimedOut):
		return signInProblem{signInTimedOut, "The sign-in took too long. Start it again."}
	case errors.Is(err, errSignInTokenBlocked):
		return signInProblem{signInTokenBlocked, "Guardian did not complete the final step of adding the account (HTTP 406)."}
	case errors.Is(err, fxa.ErrChallengeBlocked):
		return signInProblem{signInBlocked, "Guardian's security check refused this sign-in from here. Sign in with the browser option instead."}
	case fxa.HTTPStatus(err) == http.StatusTooManyRequests:
		return signInProblem{signInThrottled, "Too many attempts. Wait a while and try again."}
	}
	if errors.Is(err, resolver.ErrServersOnly) {
		return signInProblem{signInDNS, "DNS did not answer. Turn on the system DNS in Settings, or reset the settings."}
	}
	if code := proxy.FailureCode(err); code == proxy.FailureNoNetwork || code == proxy.FailureUnreachable || fxa.HTTPStatus(err) == http.StatusRequestTimeout {
		return signInProblem{signInNetwork, fxa.Message(err)}
	}
	return signInProblem{"", fxa.Message(err)}
}
