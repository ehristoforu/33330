package fxa

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"slices"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/controlplane"
)

// fetchChallengePage fetches pageURL and reports whether the response is a
// Fastly client-challenge page.
func fetchChallengePage(ctx context.Context, client *http.Client, pageURL string) (string, bool, error) {
	body, err := fetchText(ctx, client, pageURL)
	if err != nil {
		return "", false, err
	}
	isChallenge := strings.Contains(body, "/_fs-ch-") && strings.Contains(body, "Client Challenge")
	return body, isChallenge, nil
}

func fetchText(ctx context.Context, client *http.Client, rawURL string) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", err
	}
	controlplane.ApplyFirefoxHeaders(req)
	req.Header.Set("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")

	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	resp.Body.Close()
	if err != nil {
		return "", err
	}
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("GET %s returned HTTP %d", rawURL, resp.StatusCode)
	}
	return string(data), nil
}

// parseChallengeInit reads the first three arguments of an init call for the
// fetched prefix, preferring the last valid JSON form over the legacy form.
// It never evaluates JavaScript.
func parseChallengeInit(script, prefix string) ([]fastlyChallenge, string, error) {
	calls := fastlyInitStartRe.FindAllStringIndex(script, -1)
	var legacyChallenges []fastlyChallenge
	var legacyToken string
	for i := len(calls) - 1; i >= 0; i-- {
		call := calls[i]
		var challenges []fastlyChallenge
		var token, scriptPrefix string
		rest, ok := decodeChallengeInitArgs(script[call[1]-1:], &challenges, &token, &scriptPrefix)
		if !ok || scriptPrefix != prefix || token == "" || len(challenges) == 0 ||
			slices.ContainsFunc(challenges, func(c fastlyChallenge) bool { return c.Ty == "" }) {
			continue
		}
		if hasChallengeInitDelimiter(rest) {
			return challenges, token, nil
		}
		// The legacy pattern also matched flat calls with JavaScript comments
		// after the prefix. Keep that form when a real delimiter follows.
		if legacyChallenges == nil && fastlyInitCallRe.MatchString(script[call[0]:len(script)-len(rest)]) &&
			hasLegacyChallengeInitDelimiter(rest) {
			legacyChallenges, legacyToken = challenges, token
		}
	}
	if legacyChallenges != nil {
		return legacyChallenges, legacyToken, nil
	}
	return nil, "", errors.New("valid challenge init call not found in script")
}

func decodeChallengeInitArgs(rest string, destinations ...any) (string, bool) {
	for i, destination := range destinations {
		if i > 0 {
			var ok bool
			rest, ok = strings.CutPrefix(rest, ",")
			if !ok {
				return "", false
			}
		}
		decoder := json.NewDecoder(strings.NewReader(rest))
		if decoder.Decode(destination) != nil {
			return "", false
		}
		rest = strings.TrimSpace(rest[decoder.InputOffset():])
	}
	return rest, true
}

func hasChallengeInitDelimiter(rest string) bool {
	if strings.HasPrefix(rest, ")") {
		return true
	}
	after, ok := strings.CutPrefix(rest, ",")
	return ok && strings.TrimSpace(after) != ""
}

func hasLegacyChallengeInitDelimiter(rest string) bool {
	for strings.HasPrefix(rest, "/*") {
		_, after, ok := strings.Cut(rest[2:], "*/")
		if !ok {
			return false
		}
		rest = strings.TrimSpace(after)
	}
	return hasChallengeInitDelimiter(rest)
}
