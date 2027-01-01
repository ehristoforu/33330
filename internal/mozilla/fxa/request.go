package fxa

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/controlplane"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// fxaDo sends an FxA API request built by newRequest, transparently solving
// the Fastly anti-bot client challenge when the edge answers HTTP 406 (empty
// body, no FxA error payload). The request factory is invoked again after
// each successful solve because request bodies are single-use readers.
// ErrChallengeBlocked marks a call Fastly's bot check refused for good:
// its challenge could not be solved, or HTTP 406 kept coming back.
// Surfaces suggest the app's browser sign-in when they see it.
var ErrChallengeBlocked = errors.New("Guardian's security check refused this sign-in from this program")

func fxaDo(ctx context.Context, newRequest func() (*http.Request, error)) (*http.Response, error) {
	return fxaDoWith406Fallback(ctx, newRequest, nil)
}

type requestTimeoutKey struct{}

// WithRequestTimeout limits the first HTTP attempt of each FxA call.
// The caller's context still governs the whole operation, including recovery.
func WithRequestTimeout(ctx context.Context, timeout time.Duration) context.Context {
	return context.WithValue(ctx, requestTimeoutKey{}, timeout)
}

type fxaResponseBody struct {
	io.ReadCloser
	cancel context.CancelFunc
}

func (b *fxaResponseBody) Close() error {
	defer b.cancel()
	return b.ReadCloser.Close()
}

// on406 can try an alternate request when the original returns 406. It
// receives the number of completed challenge solves. A nil response and
// error leave the original challenge path available.
func fxaDoWith406Fallback(ctx context.Context, newRequest func() (*http.Request, error), on406 func(context.Context, int) (*http.Response, error)) (response *http.Response, err error) {
	requestCtx := ctx
	var cancel context.CancelFunc
	if timeout, ok := ctx.Value(requestTimeoutKey{}).(time.Duration); ok {
		requestCtx, cancel = context.WithTimeout(ctx, timeout)
	}
	defer func() {
		if cancel == nil {
			return
		}
		if response == nil {
			cancel()
			return
		}
		// The caller still needs the request context to read the body.
		response.Body = &fxaResponseBody{ReadCloser: response.Body, cancel: cancel}
	}()

	for solved := 0; ; solved++ {
		req, err := newRequest()
		if err != nil {
			return nil, err
		}
		resp, err := controlplane.Do(req.WithContext(requestCtx))
		if err != nil {
			if solved > 0 {
				logx.Warn("FxA API retry ended without an HTTP response method=%s host=%s path=%s solves=%d", req.Method, req.URL.Hostname(), req.URL.Path, solved)
			}
			return nil, err
		}
		if solved > 0 {
			logx.Info("FxA API retry returned HTTP %d method=%s host=%s path=%s solves=%d", resp.StatusCode, req.Method, req.URL.Hostname(), req.URL.Path, solved)
		}
		if resp.StatusCode != http.StatusNotAcceptable {
			return resp, nil
		}
		io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
		resp.Body.Close()

		if solved == 0 {
			if cancel != nil {
				cancel()
			}
			recoveryCtx, finishRecovery := context.WithTimeout(ctx, fxaChallengeBudget)
			requestCtx, cancel = recoveryCtx, finishRecovery
		}
		if on406 != nil {
			if alternate, err := on406(requestCtx, solved); alternate != nil || err != nil {
				return alternate, err
			}
		}
		if solved == maxChallengeAttempts {
			return nil, fmt.Errorf("%w: still HTTP 406 after %d solved challenges", ErrChallengeBlocked, solved)
		}

		logx.Info("the account server answered HTTP 406 (Fastly's bot check); solving its challenge attempt=%d", solved+1)
		if err := solveFastlyChallenge(requestCtx); err != nil {
			if requestCtx.Err() != nil {
				return nil, requestCtx.Err()
			}
			logx.Warn("Fastly challenge failed attempt=%d err=%s", solved+1, logx.Err(err))
			return nil, fmt.Errorf("%w: its challenge failed: %w", ErrChallengeBlocked, err)
		}
	}
}
