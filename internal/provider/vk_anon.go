package provider

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"strings"

	"github.com/framecraft/framecraft/internal/turn"
)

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
	name := sanitizeName(inv.Nickname, "FrameCraft")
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
