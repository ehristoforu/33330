package provider

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/url"
	"strings"

	"github.com/unitt/unitt/internal/turn"
)

const (
	okAppKey    = "CGMMEJLGDIHBABABA"
	okBase      = "https://calls.okcdn.ru/fb.do"
	okJoinBase  = "https://ok.ru/joincall/"
)

type OK struct{}

func (OK) Name() string { return "ok" }

func (OK) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	token := normalizeOKInvite(inv.Raw)
	if token == "" {
		return turn.Credentials{}, errors.New("ok: empty invite")
	}
	jar, _ := cookiejar.New(nil)
	cl := &http.Client{Jar: jar}
	page := okJoinBase + url.PathEscape(token)
	req, _ := http.NewRequestWithContext(ctx, http.MethodGet, page, nil)
	req.Header.Set("User-Agent", browserUA)
	resp, err := cl.Do(req)
	if err != nil {
		return turn.Credentials{}, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	resp.Body.Close()
	html := string(body)
	if strings.Contains(strings.ToLower(html), "captcha") && !strings.Contains(html, "data-conversation-by-link") {
		return turn.Credentials{}, errors.New("ok: captcha required")
	}

	form := url.Values{}
	form.Set("cmd", "VideoChatCall")
	form.Set("st.call.link", token)
	form.Set("st.call.dir", "JOINING")
	form.Set("st.call.ft", "CALL_AUDIO")
	form.Set("st.cmd", "anonymJoinCall")
	form.Set("st.location", "landing_anonym")
	form.Set("st.call.anonymName", sanitizeName(inv.Nickname, "Unitt"))
	req, _ = http.NewRequestWithContext(ctx, http.MethodPost, "https://ok.ru/dk", strings.NewReader(form.Encode()))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("User-Agent", browserUA)
	req.Header.Set("Referer", page)
	resp, err = cl.Do(req)
	if err != nil {
		return turn.Credentials{}, err
	}
	body, _ = io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	resp.Body.Close()
	raw := extractAttr(string(body), "data-conversation-by-link")
	if raw == "" {
		return turn.Credentials{}, errors.New("ok: conversation data not found")
	}
	var conv map[string]any
	if err := json.Unmarshal([]byte(htmlUnescape(raw)), &conv); err != nil {
		return turn.Credentials{}, fmt.Errorf("ok: conversation json: %w", err)
	}
	if c, err := ParseTurn(conv); err == nil {
		return c, nil
	}
	if ice, ok := conv["iceServers"]; ok {
		return ParseTurn(ice)
	}
	return turn.Credentials{}, ErrNoTURN
}

// okAnonymLogin returns a session key for the OK Calls API.
func okAnonymLogin(ctx context.Context, sessionData map[string]any) (string, error) {
	return okAnonymLoginWithKey(ctx, okBase, okAppKey, sessionData)
}

func okAnonymLoginWithKey(ctx context.Context, endpoint, appKey string, sessionData map[string]any) (string, error) {
	return okAnonymLoginWithKeyOrigin(ctx, endpoint, appKey, sessionData, "https://vk.ru")
}

func okAnonymLoginWithKeyOrigin(ctx context.Context, endpoint, appKey string, sessionData map[string]any, origin string) (string, error) {
	if endpoint == "" {
		endpoint = okBase
	}
	b, _ := json.Marshal(sessionData)
	form := url.Values{}
	form.Set("session_data", string(b))
	form.Set("method", "auth.anonymLogin")
	form.Set("format", "JSON")
	form.Set("application_key", appKey)
	var out map[string]any
	if err := postFormWithOrigin(ctx, endpoint, form, origin, &out); err != nil {
		return "", err
	}
	if errMsg := okAPIError(out); errMsg != "" {
		return "", fmt.Errorf("ok anonymLogin: %s", errMsg)
	}
	if s := firstString(out, "session_key"); s != "" {
		return s, nil
	}
	if sd, ok := out["session_data"].(map[string]any); ok {
		if s := firstString(sd, "session_key", "sessionKey"); s != "" {
			return s, nil
		}
	}
	return "", errors.New("ok: no session_key")
}

func okJoinConversation(ctx context.Context, sessionKey, joinLink string) (turn.Credentials, error) {
	return okJoinConversationAt(ctx, okBase, sessionKey, joinLink)
}

func okJoinConversationAt(ctx context.Context, endpoint, sessionKey, joinLink string) (turn.Credentials, error) {
	if endpoint == "" {
		endpoint = okBase
	}
	q := url.Values{}
	q.Set("joinLink", joinLink)
	q.Set("isVideo", "false")
	q.Set("protocolVersion", "5")
	q.Set("capabilities", "2F7F")
	q.Set("method", "vchat.joinConversationByLink")
	q.Set("format", "JSON")
	q.Set("application_key", okAppKey)
	q.Set("session_key", sessionKey)
	var out map[string]any
	// Как VkApiJoin в examples: параметры формой в теле POST, а не в URL.
	if err := postFormJSON(ctx, endpoint, q, &out); err != nil {
		return turn.Credentials{}, err
	}
	if errMsg := okAPIError(out); errMsg != "" {
		return turn.Credentials{}, fmt.Errorf("ok join: %s", errMsg)
	}
	if c, err := ParseTurn(out); err == nil {
		return c, nil
	}
	if c, err := ParseTurn(out["turn_server"]); err == nil {
		return c, nil
	}
	return turn.Credentials{}, ErrNoTURN
}

func okAPIError(out map[string]any) string {
	if out == nil {
		return ""
	}
	if e, ok := out["error"].(map[string]any); ok {
		code := fmt.Sprint(e["error_code"])
		msg := firstString(e, "error_msg")
		if code != "" || msg != "" {
			return fmt.Sprintf("%s %s", code, msg)
		}
	}
	if msg := firstString(out, "error_msg"); msg != "" {
		return fmt.Sprintf("%v %s", out["error_code"], msg)
	}
	return ""
}

func postFormJSON(ctx context.Context, rawurl string, form url.Values, out any) error {
	return postFormWithOrigin(ctx, rawurl, form, "https://vk.ru", out)
}

func postFormWithOrigin(ctx context.Context, rawurl string, form url.Values, origin string, out any) error {
	var body io.Reader
	if form != nil {
		body = strings.NewReader(form.Encode())
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, rawurl, body)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", browserUA)
	req.Header.Set("Accept", "application/json")
	// Как референсы (VkApiJoin, MRTT): Origin/Referer обязательны. У VK/OK это
	// https://vk.ru, у MAX — https://web.max.ru.
	if origin == "" {
		origin = "https://vk.ru"
	}
	req.Header.Set("Origin", origin)
	req.Header.Set("Referer", origin+"/")
	if form != nil {
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	}
	resp, err := httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if resp.StatusCode >= 400 {
		return fmt.Errorf("http %d: %s", resp.StatusCode, clip(string(b), 300))
	}
	if err := json.Unmarshal(b, out); err != nil {
		return fmt.Errorf("json: %w: %s", err, clip(string(b), 200))
	}
	return nil
}

const browserUA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}

func sanitizeName(s, def string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return def
	}
	if len(s) > 40 {
		s = s[:40]
	}
	return s
}

func extractAttr(html, name string) string {
	needle := name + "="
	i := strings.Index(html, needle)
	if i < 0 {
		return ""
	}
	rest := html[i+len(needle):]
	if rest == "" {
		return ""
	}
	q := rest[0]
	if q != '"' && q != '\'' {
		return ""
	}
	rest = rest[1:]
	j := strings.IndexByte(rest, q)
	if j < 0 {
		return ""
	}
	return rest[:j]
}

func htmlUnescape(s string) string {
	r := strings.NewReplacer(
		"&quot;", `"`, "&#34;", `"`, "&#39;", "'", "&amp;", "&",
		"&lt;", "<", "&gt;", ">", "&#x2F;", "/", "&nbsp;", " ",
	)
	return r.Replace(s)
}
