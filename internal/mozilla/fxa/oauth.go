package fxa

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"

	"github.com/framecraft/framecraft/internal/mozilla/controlplane"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

func fxaOAuthToken(ctx context.Context, sessionToken string, sendHTTP2 func(*http.Request) (*http.Response, error)) (*TokenResponse, error) {
	hawkID, hawkKey, err := deriveHawkCredentials(sessionToken, "sessionToken")
	if err != nil {
		return nil, fmt.Errorf("deriving hawk credentials: %w", err)
	}

	body := map[string]interface{}{
		"client_id":   firefoxClientID,
		"grant_type":  "fxa-credentials",
		"scope":       oauthScope,
		"access_type": "offline",
	}
	bodyJSON, _ := json.Marshal(body)

	tokenURL := fxaAuthServer + "/oauth/token"

	newRequest := func(ctx context.Context) (*http.Request, error) {
		authHeader, err := hawkHeader("POST", tokenURL, hawkID, hawkKey, string(bodyJSON))
		if err != nil {
			return nil, fmt.Errorf("generating hawk header: %w", err)
		}
		req, err := newOAuthJSONRequest(ctx, tokenURL, bodyJSON)
		if err != nil {
			return nil, fmt.Errorf("creating oauth token request: %w", err)
		}
		req.Header.Set("Authorization", authHeader)
		return req, nil
	}
	resp, err := fxaDoWith406Fallback(ctx, func() (*http.Request, error) {
		return newRequest(ctx)
	}, func(ctx context.Context, solved int) (*http.Response, error) {
		if sendHTTP2 != nil && solved <= 1 {
			if response, err := tryOAuthTokenHTTP2(ctx, newRequest, sendHTTP2); response != nil || err != nil {
				return response, err
			}
		}
		return exchangeSessionWithOAuthCode(ctx, hawkID, hawkKey)
	})
	if err != nil {
		return nil, fmt.Errorf("oauth token request: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, newFxaAPIError(resp.StatusCode, []byte(controlplane.ReadErrorBody(resp.Body)))
	}
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("reading token response: %w", err)
	}

	var tok TokenResponse
	if err := json.Unmarshal(data, &tok); err != nil {
		return nil, fmt.Errorf("parsing token response: %w", err)
	}
	if tok.AccessToken == "" || tok.RefreshToken == "" {
		return nil, errors.New("OAuth sign-in response is missing account tokens")
	}
	return &tok, nil
}

// tryOAuthTokenHTTP2 repeats the same grant over HTTP/2. If that transport
// cannot reach FxA or is also challenged, the existing recovery can continue.
func tryOAuthTokenHTTP2(ctx context.Context, newRequest func(context.Context) (*http.Request, error), send func(*http.Request) (*http.Response, error)) (*http.Response, error) {
	req, err := newRequest(ctx)
	if err != nil {
		return nil, err
	}
	resp, err := send(req)
	if err != nil {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		if !errors.Is(err, controlplane.ErrDirectHTTP2Unavailable) {
			logx.Info("direct OAuth HTTP/2 retry ended without an HTTP response")
		}
		return nil, nil
	}
	logx.Info("direct OAuth HTTP/2 retry returned HTTP %d", resp.StatusCode)
	if resp.StatusCode == http.StatusNotAcceptable {
		resp.Body.Close()
		return nil, nil
	}
	return resp, nil
}

func fxaRefreshToken(ctx context.Context, refreshToken string) (*TokenResponse, error) {
	body := map[string]interface{}{
		"client_id":     firefoxClientID,
		"grant_type":    "refresh_token",
		"refresh_token": refreshToken,
		"scope":         oauthScope,
	}
	bodyJSON, _ := json.Marshal(body)

	newRequest := func(tokenURL string) (*http.Request, error) {
		req, err := newOAuthJSONRequest(ctx, tokenURL, bodyJSON)
		if err != nil {
			return nil, fmt.Errorf("creating refresh request: %w", err)
		}
		return req, nil
	}
	resp, err := requestOAuthRefresh(ctx, newRequest)
	if err != nil {
		return nil, fmt.Errorf("refresh request: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, newFxaAPIError(resp.StatusCode, []byte(controlplane.ReadErrorBody(resp.Body)))
	}
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("reading refresh response: %w", err)
	}

	var tok TokenResponse
	if err := json.Unmarshal(data, &tok); err != nil {
		return nil, fmt.Errorf("parsing refresh response: %w", err)
	}
	// Refresh response may not include a new refresh_token; keep the old one
	if tok.RefreshToken == "" {
		tok.RefreshToken = refreshToken
	}
	return &tok, nil
}

func requestOAuthRefresh(ctx context.Context, newRequest func(string) (*http.Request, error)) (*http.Response, error) {
	const primary = fxaAuthServer + "/oauth/token"
	req, err := newRequest(primary)
	if err != nil {
		return nil, err
	}
	if resp, err, handled := controlplane.TryRenewalTunnel(req); handled {
		return resp, err
	}
	return fxaDoWith406Fallback(ctx, func() (*http.Request, error) {
		return newRequest(primary)
	}, func(ctx context.Context, solved int) (*http.Response, error) {
		if solved != 0 {
			return nil, nil
		}
		req, err := newRequest(fxaOAuthTokenURL)
		if err != nil {
			return nil, err
		}
		return refreshAtOAuthEndpoint(req.WithContext(ctx))
	})
}

// Both Mozilla token endpoints use the same refresh-token store. The
// OAuth endpoint cannot exchange the Hawk session credential used at sign-in.
func refreshAtOAuthEndpoint(req *http.Request) (*http.Response, error) {
	resp, err := controlplane.Do(req)
	if err != nil {
		return nil, nil
	}
	if resp.StatusCode == http.StatusOK {
		logx.Info("OAuth refresh accepted by Guardian's OAuth endpoint after HTTP 406")
		return resp, nil
	}
	defer resp.Body.Close()
	switch resp.StatusCode {
	case http.StatusNotAcceptable:
		return nil, nil
	case http.StatusBadRequest:
		apiErr := newFxaAPIError(resp.StatusCode, []byte(controlplane.ReadErrorBody(resp.Body)))
		if apiErr.Errno == fxaErrnoInvalidToken {
			apiErr.Body = "invalid refresh token"
			return nil, apiErr
		}
	}
	return nil, fmt.Errorf("Guardian's OAuth endpoint returned HTTP %d", resp.StatusCode)
}
