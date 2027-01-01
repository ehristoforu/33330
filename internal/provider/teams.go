package provider

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	neturl "net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"github.com/framecraft/framecraft/internal/turn"
)

const (
	teamsBaseURL = "https://u.myteam.vmailru.net/api/v149"
	teamsOKURL   = "https://calls.okcdn.ru/fb.do"
	teamsAppKey  = "CIAPPDKGDIHBABABA"
	teamsWimKey  = "ic1zmlWFTdkiTnkL"

	teamsUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

	teamsExpiryMargin = 10 * time.Minute
	teamsMinInterval  = time.Second
	teamsAttempts     = 3
	teamsReuseMinLeft = 30 * time.Minute
	teamsLifetime     = 10 * time.Minute
)

type Teams struct{}

func (Teams) Name() string { return "vk-teams" }

var (
	teamsMu       sync.Mutex
	teamsCached   turn.Credentials
	teamsCachedAt time.Time
	teamsExpires  time.Time
	teamsLastMint time.Time
)

func (Teams) Credentials(ctx context.Context, _ Invite) (turn.Credentials, error) {
	teamsMu.Lock()
	defer teamsMu.Unlock()

	now := time.Now()
	if teamsCached.Username != "" && now.Add(teamsReuseMinLeft).Before(teamsExpires) {
		return teamsCached, nil
	}
	if creds, expires, ok := teamsFromStore(now); ok {
		teamsCached = creds
		teamsExpires = expires
		teamsCachedAt = now
		return creds, nil
	}

	if wait := teamsMinInterval - now.Sub(teamsLastMint); wait > 0 {
		select {
		case <-ctx.Done():
			return turn.Credentials{}, ctx.Err()
		case <-time.After(wait):
		}
	}

	var lastErr error
	for attempt := 1; attempt <= teamsAttempts; attempt++ {
		creds, err := mintTeams(ctx)
		teamsLastMint = time.Now()
		if err == nil {
			teamsCached = creds.Credentials
			teamsCachedAt = time.Now()
			teamsExpires = creds.expireAt
			saveTeamsToStore(creds.Credentials, creds.expireAt)
			return creds.Credentials, nil
		}
		lastErr = err
		if ctx.Err() != nil {
			break
		}
		if strings.Contains(strings.ToLower(err.Error()), "rate limit") {
			break
		}
		select {
		case <-ctx.Done():
			return turn.Credentials{}, ctx.Err()
		case <-time.After(time.Duration(attempt) * time.Second):
		}
	}
	return turn.Credentials{}, lastErr
}

type cachedCreds struct {
	turn.Credentials
	expireAt time.Time
}

type teamsPost func(ctx context.Context, url, contentType, body string, headers map[string]string) (map[string]any, string, error)

var teamsNewPost = func() teamsPost { return realTeamsPost }

func realTeamsPost(ctx context.Context, url, contentType, body string, headers map[string]string) (map[string]any, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, strings.NewReader(body))
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("User-Agent", teamsUserAgent)
	req.Header.Set("Accept", "*/*")
	req.Header.Set("Content-Type", contentType)
	req.Header.Set("Origin", "https://myteam.mail.ru")
	req.Header.Set("Referer", "https://myteam.mail.ru/")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil, "", err
	}
	var out map[string]any
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, "", fmt.Errorf("HTTP %d, ответ не JSON", resp.StatusCode)
	}
	return out, resp.Header.Get("Date"), nil
}

func mintTeams(ctx context.Context) (cachedCreds, error) {
	deviceID := uuid.NewString()
	post := teamsNewPost()
	var serverDate string

	call := func(step, url, contentType, body string, headers map[string]string) (map[string]any, error) {
		resp, date, err := post(ctx, url, contentType, body, headers)
		if err != nil {
			return nil, fmt.Errorf("VK Teams %s: %w", step, err)
		}
		serverDate = date
		return resp, nil
	}
	postJSON := func(step, path string, payload any, headers map[string]string) (map[string]any, error) {
		body, err := json.Marshal(payload)
		if err != nil {
			return nil, fmt.Errorf("VK Teams %s: %w", step, err)
		}
		return call(step, teamsBaseURL+path, "application/json", string(body), headers)
	}
	postForm := func(step, url string, form neturl.Values) (map[string]any, error) {
		return call(step, url, "application/x-www-form-urlencoded", form.Encode(), nil)
	}
	need := func(step string, resp map[string]any, key string) (string, error) {
		if v, ok := teamsFind(resp, key).(string); ok && v != "" {
			return v, nil
		}
		return "", fmt.Errorf("VK Teams %s: в ответе нет %s (%s)", step, key, teamsErrorSummary(resp))
	}

	resp, err := postJSON("guest", "/rapi/auth/guest", map[string]any{
		"reqId":  fmt.Sprintf("78200-%d", time.Now().Unix()),
		"params": map[string]any{"name": generateName(), "scopes": []string{"calls/probe"}},
	}, nil)
	if err != nil {
		return cachedCreds{}, err
	}
	guestToken, err := need("guest", resp, "token")
	if err != nil {
		return cachedCreds{}, err
	}
	sn, err := need("guest", resp, "sn")
	if err != nil {
		return cachedCreds{}, err
	}

	resp, err = postForm("startSession", teamsBaseURL+"/wim/aim/startSession", neturl.Values{
		"ts":             {strconv.FormatInt(time.Now().Unix(), 10)},
		"a":              {guestToken},
		"userSn":         {sn},
		"k":              {teamsWimKey},
		"view":           {"online"},
		"clientName":     {"webVKTeams"},
		"language":       {"en-US"},
		"deviceId":       {deviceID},
		"sessionTimeout": {"2592000"},
		"assertCaps":     {"094613584C7F11D18222444553540000,0946135C4C7F11D18222444553540000"},
		"events":         {"myInfo,presence,webrtcMsg"},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	aimsid, err := need("startSession", resp, "aimsid")
	if err != nil {
		return cachedCreds{}, err
	}

	resp, err = postJSON("getAuthToken", "/rapi/okcalls/getAuthToken", map[string]any{
		"reqId":  fmt.Sprintf("10711-%d", time.Now().Unix()),
		"aimsid": aimsid,
	}, map[string]string{"X-Teams-Aimsid": aimsid})
	if err != nil {
		return cachedCreds{}, err
	}
	authToken, err := need("getAuthToken", resp, "token")
	if err != nil {
		return cachedCreds{}, err
	}

	sessionData, err := json.Marshal(map[string]any{
		"version":        3,
		"device_id":      deviceID,
		"client_version": "1.1",
		"client_type":    "SDK_JS",
		"auth_token":     authToken,
	})
	if err != nil {
		return cachedCreds{}, fmt.Errorf("VK Teams anonymLogin: %w", err)
	}
	resp, err = postForm("anonymLogin", teamsOKURL, neturl.Values{
		"method":          {"auth.anonymLogin"},
		"application_key": {teamsAppKey},
		"format":          {"JSON"},
		"session_data":    {string(sessionData)},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	sessionKey, err := need("anonymLogin", resp, "session_key")
	if err != nil {
		return cachedCreds{}, err
	}

	resp, err = postForm("startConversation", teamsOKURL, neturl.Values{
		"method":          {"vchat.startConversation"},
		"application_key": {teamsAppKey},
		"format":          {"JSON"},
		"session_key":     {sessionKey},
		"anonymToken":     {authToken},
		"conversationId":  {uuid.NewString()},
		"isVideo":         {"false"},
		"protocolVersion": {"6"},
		"createJoinLink":  {"true"},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	srv, ok := teamsFind(resp, "turn_server").(map[string]any)
	if !ok {
		return cachedCreds{}, fmt.Errorf("VK Teams startConversation: в ответе нет turn_server (%s)", teamsErrorSummary(resp))
	}
	user, _ := srv["username"].(string)
	pass, _ := srv["credential"].(string)
	var urls []string
	if list, ok := srv["urls"].([]any); ok {
		for _, item := range list {
			if s, ok := item.(string); ok {
				urls = append(urls, s)
			}
		}
	}
	urls = turnURLsToCredentials(urls)
	if user == "" || pass == "" || len(urls) == 0 {
		return cachedCreds{}, fmt.Errorf("VK Teams startConversation: неполный turn_server")
	}
	return cachedCreds{
		Credentials: turn.Credentials{Username: user, Password: pass, URLs: urls},
		expireAt:    teamsExpiry(user, serverDate, time.Now()),
	}, nil
}
