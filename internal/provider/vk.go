package provider

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/turn"
)

const (
	vkClientID     = "6287487"
	vkClientSecret = "MuAxFaKDYDOICzGnEOhp"
	vkCallsID      = "8093730"
	vkAPIVersion   = "5.275"
)

type VK struct{}

func (VK) Name() string { return "vk" }

// Credentials uses the account token path. Anonymous access was disabled by VK
// on 2026-12-02; VKAnon is kept only for old links and will usually fail.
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
	// Прямой путь не дал креды — просим приложение (WebView/API в Android),
	// как VK_AUTH_REQUIRED в qWDTT. Ждём до 90с, потом отдаём исходную ошибку.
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

// vkCredCache — как в qWDTT: TURN-набор живёт ~9 минут и переиспользуется
// между подключениями, чтобы не выжигать квоту и не ловить rate limit 29.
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

// VKInvalidate сбрасывает кэш кредов — вызывать при 401 от TURN,
// чтобы следующий Dial взял свежий набор, а не протухший.
func VKInvalidate(inv Invite) {
	vkCredCache.Lock()
	defer vkCredCache.Unlock()
	if vkCredCache.key == vkCacheKey(inv) {
		vkCredCache.key = ""
		vkCredCache.val = turn.Credentials{}
	}
}

// в qWDTT (600–1000мс): иначе VK отвечает rate limit.
// vkFetchThrottle — не чаще одного запроса кредов в ~800мс, как сериализация
// в qWDTT (600–1000мс): иначе VK отвечает rate limit.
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
		"client_version": 1.1,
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

type VKAnon struct{}

func (VKAnon) Name() string { return "vk-anon" }

func (VKAnon) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	hashes := splitVKInvites(inv.Raw)
	if len(hashes) == 0 {
		return turn.Credentials{}, errors.New("vk-anon: empty invite")
	}
	var lastErr error
	for _, hash := range hashes {
		c, err := vkAnonOne(ctx, hash, inv)
		if err == nil {
			return c, nil
		}
		lastErr = err
		if errors.Is(err, ErrDisabled) {
			return turn.Credentials{}, err
		}
	}
	return turn.Credentials{}, lastErr
}

func vkAnonOne(ctx context.Context, hash string, inv Invite) (turn.Credentials, error) {
	link := "https://vk.com/call/join/" + hash
	deviceID := inv.DeviceID
	if deviceID == "" {
		deviceID = randomID()
	}
	name := sanitizeName(inv.Nickname, "Unitt")
	// Step 1: anonymous token.
	form := url.Values{}
	form.Set("client_id", vkClientID)
	form.Set("token_type", "messages")
	form.Set("client_secret", vkClientSecret)
	form.Set("version", "1")
	form.Set("app_id", vkClientID)
	var step1 map[string]any
	if err := postFormJSON(ctx, "https://login.vk.ru/?act=get_anonym_token", form, &step1); err != nil {
		return turn.Credentials{}, err
	}
	anon := firstString(step1, "data", "access_token", "token")
	if anon == "" {
		return turn.Credentials{}, fmt.Errorf("vk-anon: no token: %s", clip(fmt.Sprint(step1), 200))
	}
	// Step 2: preview.
	form = url.Values{}
	form.Set("vk_join_link", link)
	form.Set("fields", "photo_200")
	form.Set("access_token", anon)
	var prev map[string]any
	_ = postFormJSON(ctx, "https://api.vk.ru/method/calls.getCallPreview?v=5.275&client_id="+vkClientID, form, &prev)
	userID, secret := "", ""
	if r, ok := prev["response"].(map[string]any); ok {
		userID = fmt.Sprint(r["user_id"])
		secret = firstString(r, "secret")
	}
	// Step 3: anonymous call token.
	form = url.Values{}
	form.Set("vk_join_link", link)
	form.Set("name", name)
	form.Set("access_token", anon)
	if userID != "" {
		form.Set("user_id", userID)
	}
	if secret != "" {
		form.Set("secret", secret)
	}
	var step3 map[string]any
	if err := postFormJSON(ctx, "https://api.vk.ru/method/calls.getAnonymousToken?v=5.275&client_id="+vkClientID, form, &step3); err != nil {
		return turn.Credentials{}, err
	}
	if e, ok := step3["error"].(map[string]any); ok {
		code := fmt.Sprint(e["error_code"])
		if code == "9000" || strings.Contains(strings.ToLower(fmt.Sprint(e["error_msg"])), "anonymous") {
			return turn.Credentials{}, ErrDisabled
		}
		return turn.Credentials{}, fmt.Errorf("vk-anon: %s", firstString(e, "error_msg"))
	}
	anonToken := ""
	if r, ok := step3["response"].(map[string]any); ok {
		anonToken = firstString(r, "token", "call_token")
	}
	if anonToken == "" {
		anonToken = firstString(step3, "token")
	}
	if anonToken == "" {
		return turn.Credentials{}, errors.New("vk-anon: no anonymous call token")
	}
	sessionKey, err := okAnonymLogin(ctx, map[string]any{
		"device_id":      deviceID,
		"client_version": "1.1",
		"client_type":    "SDK_JS",
		"version":        2,
	})
	if err != nil {
		return turn.Credentials{}, err
	}
	return okJoinWithAnon(ctx, sessionKey, link, anonToken)
}

func okJoinWithAnon(ctx context.Context, sessionKey, link, anonToken string) (turn.Credentials, error) {
	q := url.Values{}
	q.Set("joinLink", link)
	q.Set("isVideo", "false")
	q.Set("protocolVersion", "5")
	q.Set("capabilities", "2F7F")
	q.Set("anonymToken", anonToken)
	q.Set("method", "vchat.joinConversationByLink")
	q.Set("format", "JSON")
	q.Set("application_key", okAppKey)
	q.Set("session_key", sessionKey)
	var out map[string]any
	// Как остальные join-вызовы: параметры формой в теле POST.
	if err := postFormJSON(ctx, okBase, q, &out); err != nil {
		return turn.Credentials{}, err
	}
	return ParseTurn(out)
}

func inviteURL(raw string) string {
	s := strings.TrimSpace(raw)
	if strings.Contains(s, "/call/join/") {
		return s
	}
	h := normalizeVKInvite(s)
	if h == "" {
		return ""
	}
	return "https://vk.com/call/join/" + h
}

func randomID() string {
	var b [8]byte
	_, _ = rand.Read(b[:])
	return hex.EncodeToString(b[:])
}
