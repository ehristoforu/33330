package provider

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/turn"
)

const (
	vkClientID     = "6287487"
	vkClientSecret = "MuAxFaKDYDOICzGnEOhp"
	vkCallsID      = "8093730"
	vkAPIVersion   = "5.275"
)

type VK struct{}

func (VK) Name() string { return "vk" }

func (VK) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	if inv.VKToken == "" {
		return turn.Credentials{}, ErrNeedAccount
	}
	if c, ok := vkCredCache.get(inv); ok {
		return c, nil
	}
	if c, ok := injectedGet(inv.Raw); ok {
		return c, nil
	}
	vkFetchThrottle(ctx)
	c, err := vkCredentialsUncached(ctx, inv)
	if err == nil {
		vkCredCache.put(inv, c)
		return c, nil
	}
	link := inv.Raw
	if h := splitVKInvites(inv.Raw); len(h) > 0 {
		link = h[0]
	}
	fmt.Printf("VK_AUTH_REQUIRED|%s\n", link)
	if c, ok := waitInjected(ctx, link, 90*time.Second); ok {
		return c, nil
	}
	return turn.Credentials{}, err
}

func waitInjected(ctx context.Context, link string, timeout time.Duration) (turn.Credentials, bool) {
	dl := time.Now().Add(timeout)
	for time.Now().Before(dl) {
		if c, ok := injectedGet(link); ok {
			return c, true
		}
		select {
		case <-ctx.Done():
			return turn.Credentials{}, false
		case <-time.After(500 * time.Millisecond):
		}
	}
	return turn.Credentials{}, false
}

type vkCache struct {
	sync.Mutex
	key string
	val turn.Credentials
	exp time.Time
}

var vkCredCache vkCache

func vkCacheKey(inv Invite) string {
	h := sha256.Sum256([]byte(inv.Provider + "\x00" + inv.Raw + "\x00" + inv.VKToken + "\x00" + inv.DeviceID))
	return hex.EncodeToString(h[:])
}

func (c *vkCache) get(inv Invite) (turn.Credentials, bool) {
	k := vkCacheKey(inv)
	c.Lock()
	defer c.Unlock()
	if c.key == k && time.Now().Before(c.exp) && len(c.val.URLs) > 0 {
		return c.val, true
	}
	return turn.Credentials{}, false
}

func (c *vkCache) put(inv Invite, v turn.Credentials) {
	c.Lock()
	defer c.Unlock()
	c.key = vkCacheKey(inv)
	c.val = v
	c.exp = time.Now().Add(9 * time.Minute)
}

func VKInvalidate(inv Invite) {
	vkCredCache.Lock()
	defer vkCredCache.Unlock()
	if vkCredCache.key == vkCacheKey(inv) {
		vkCredCache.key = ""
		vkCredCache.val = turn.Credentials{}
	}
}

var vkFetchMu sync.Mutex
var vkLastFetch time.Time

func vkFetchThrottle(ctx context.Context) {
	vkFetchMu.Lock()
	wait := 800*time.Millisecond - time.Since(vkLastFetch)
	if wait <= 0 {
		vkLastFetch = time.Now()
		vkFetchMu.Unlock()
		return
	}
	vkFetchMu.Unlock()
	select {
	case <-ctx.Done():
	case <-time.After(wait):
	}
	vkFetchMu.Lock()
	vkLastFetch = time.Now()
	vkFetchMu.Unlock()
}

func vkCredentialsUncached(ctx context.Context, inv Invite) (turn.Credentials, error) {
	hashes := splitVKInvites(inv.Raw)
	if len(hashes) == 0 {
		link, err := vkStartCall(ctx, inv.VKToken)
		if err != nil {
			return turn.Credentials{}, err
		}
		h := normalizeVKInvite(link)
		if h == "" {
			return turn.Credentials{}, errors.New("vk: empty join_link from calls.start")
		}
		hashes = []string{h}
	}
	var lastErr error
	for _, h := range hashes {
		c, err := vkJoinWithToken(ctx, inv.VKToken, h, inv.DeviceID)
		if err == nil {
			return c, nil
		}
		lastErr = err
	}
	return turn.Credentials{}, lastErr
}

func vkStartCall(ctx context.Context, token string) (string, error) {
	var lastErr error
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			select {
			case <-ctx.Done():
				return "", ctx.Err()
			case <-time.After(time.Duration(attempt*2) * time.Second):
			}
		}
		form := url.Values{}
		form.Set("access_token", token)
		form.Set("v", "5.199")
		var out map[string]any
		if err := postFormJSON(ctx, "https://api.vk.ru/method/calls.start", form, &out); err != nil {
			lastErr = err
			continue
		}
		if e, ok := out["error"].(map[string]any); ok {
			msg := firstString(e, "error_msg", "error_code")
			lastErr = fmt.Errorf("vk calls.start: %v", msg)
			if fmt.Sprint(e["error_code"]) == "10" {
				continue
			}
			return "", lastErr
		}
		r, _ := out["response"].(map[string]any)
		link := firstString(r, "join_link", "joinLink")
		if link == "" {
			return "", errors.New("vk: calls.start returned no join_link")
		}
		return link, nil
	}
	return "", lastErr
}

func vkJoinWithToken(ctx context.Context, token, hash, deviceID string) (turn.Credentials, error) {
	if deviceID == "" {
		deviceID = randomID()
	}
	form := url.Values{}
	form.Set("access_token", token)
	form.Set("env", "production")
	form.Set("v", vkAPIVersion)
	var call map[string]any
	if err := postFormJSON(ctx, "https://api.vk.ru/method/messages.getCallToken", form, &call); err != nil {
		return turn.Credentials{}, err
	}
	if e, ok := call["error"].(map[string]any); ok {
		return turn.Credentials{}, fmt.Errorf("vk getCallToken: %v %s", e["error_code"], firstString(e, "error_msg"))
	}
	callToken := ""
	endpoint := okBase
	if r, ok := call["response"].(map[string]any); ok {
		callToken = firstString(r, "token", "call_token")
		if ep := okEndpointFromVK(firstString(r, "api_base_url")); ep != "" {
			endpoint = ep
		}
	}
	if callToken == "" {
		return turn.Credentials{}, fmt.Errorf("vk: no call token: %s", clip(fmt.Sprint(call), 200))
	}
	sessionKey, err := okAnonymLoginWithKey(ctx, endpoint, okAppKey, map[string]any{
		"auth_token":     callToken,
		"client_type":    "SDK_JS",
		"client_version": "1.0.1",
		"device_id":      deviceID,
		"version":        3,
	})
	if err != nil {
		return turn.Credentials{}, err
	}
	return okJoinConversationAt(ctx, endpoint, sessionKey, hash)
}

func okEndpointFromVK(apiBase string) string {
	u, err := url.Parse(strings.TrimSpace(apiBase))
	if err != nil || u.Scheme != "https" {
		return ""
	}
	h := strings.ToLower(u.Hostname())
	if strings.HasSuffix(h, ".okcdn.ru") || strings.HasSuffix(h, ".ok.ru") || h == "ok.ru" {
		return strings.TrimRight(apiBase, "/") + "/fb.do"
	}
	return ""
}

func splitVKInvites(raw string) []string {
	parts := strings.FieldsFunc(raw, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
	})
	var out []string
	for _, p := range parts {
		h := normalizeVKInvite(p)
		if h != "" {
			out = append(out, h)
		}
	}
	return out
}
