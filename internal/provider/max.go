package provider

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"time"

	"github.com/gorilla/websocket"
	"github.com/unitt/unitt/internal/turn"
)

const (
	maxAPIKey   = "CNHIJPLGDIHBABABA"
	maxOrigin   = "https://web.max.ru"
	maxCallsAPI = "https://calls.okcdn.ru/fb.do"
	maxOnemeWS  = "wss://ws-api.oneme.ru/websocket"
	maxAppVer   = "26.10.3"
)

// MAX едет на том же Calls-бэкенде, что и VK. Отличия (см. MRTT rust-client/max_calls.rs):
//  1. application_key CNHIJPLGDIHBABABA;
//  2. call_token получается через WS wss://ws-api.oneme.ru (INIT opcode 6 → LOGIN 19 → 158),
//     а НЕ из пользовательского токена напрямую;
//  3. звонок создаётся внутри группы через vchat.startConversation с payload.chat_id;
//  4. Origin https://web.max.ru.
type MAX struct{}

func (MAX) Name() string { return "max" }

func (MAX) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	if inv.MAXToken == "" {
		return turn.Credentials{}, ErrNeedAccount
	}
	group := inv.MAXGroup
	if group == "" {
		group = inv.Raw
	}
	if group == "" {
		return turn.Credentials{}, errors.New("max: group id required")
	}
	deviceID := inv.DeviceID
	if deviceID == "" {
		deviceID = randomID()
	}
	callToken, err := maxCallTokenViaWS(ctx, inv.MAXToken, deviceID)
	if err != nil {
		return turn.Credentials{}, err
	}
	sessionKey, err := okAnonymLoginWithKeyOrigin(ctx, maxCallsAPI, maxAPIKey, map[string]any{
		"auth_token":     callToken,
		"client_type":    "SDK_JS",
		"client_version": 1.1,
		"device_id":      deviceID,
		"version":        3,
	}, maxOrigin)
	if err != nil {
		return turn.Credentials{}, err
	}
	convID := uuidv4()
	payload, _ := json.Marshal(map[string]any{"is_video": false, "chat_id": group})
	startForm := url.Values{}
	startForm.Set("conversationId", convID)
	startForm.Set("isVideo", "false")
	startForm.Set("protocolVersion", "5")
	startForm.Set("payload", string(payload))
	startForm.Set("method", "vchat.startConversation")
	startForm.Set("format", "JSON")
	startForm.Set("application_key", maxAPIKey)
	startForm.Set("session_key", sessionKey)
	var start map[string]any
	// startConversation у MAX часто отвечает VCHAT_DETAILED_ERROR, но TURN
	// выдаёт getConversationParams по локальному conversationId.
	_ = postFormWithOrigin(ctx, maxCallsAPI, startForm, maxOrigin, &start)
	if s := conversationID(start); s != "" {
		convID = s
	}

	paramsForm := url.Values{}
	paramsForm.Set("conversationId", convID)
	paramsForm.Set("method", "vchat.getConversationParams")
	paramsForm.Set("format", "JSON")
	paramsForm.Set("application_key", maxAPIKey)
	paramsForm.Set("session_key", sessionKey)
	var params map[string]any
	if err := postFormWithOrigin(ctx, maxCallsAPI, paramsForm, maxOrigin, &params); err != nil {
		return turn.Credentials{}, err
	}
	if errMsg := okAPIError(params); errMsg != "" {
		return turn.Credentials{}, fmt.Errorf("max: %s", errMsg)
	}
	if c, err := ParseTurn(params); err == nil {
		return c, nil
	}
	if c, err := ParseTurn(params["turn_server"]); err == nil {
		return c, nil
	}
	return turn.Credentials{}, fmt.Errorf("max: no turn in response: %s", clip(fmt.Sprint(params), 300))
}

// maxCallTokenViaWS повторяет oneme-хендшейк из MRTT: INIT(6) → LOGIN(19) → 158,
// в ответе 158 лежит payload.token — call_token для auth.anonymLogin.
func maxCallTokenViaWS(ctx context.Context, accessToken, deviceID string) (string, error) {
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	hdr := http.Header{}
	hdr.Set("Origin", maxOrigin)
	hdr.Set("User-Agent", "Mozilla/5.0 Chrome/144.0.0.0 Safari/537.36")
	d := websocket.Dialer{HandshakeTimeout: 10 * time.Second}
	conn, _, err := d.DialContext(ctx, maxOnemeWS, hdr)
	if err != nil {
		return "", fmt.Errorf("max ws: %w", err)
	}
	defer conn.Close()
	seq := int64(1)
	send := func(opcode int64, payload any) error {
		seq++
		m := map[string]any{"ver": 11, "cmd": 0, "seq": seq, "opcode": opcode, "payload": payload}
		_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		return conn.WriteJSON(m)
	}
	ua := map[string]any{
		"deviceType": "WEB", "pushDeviceType": "WEBPUSH", "locale": "ru",
		"deviceLocale": "ru", "osVersion": "Windows", "deviceName": "Chrome",
		"headerUserAgent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36",
		"appVersion":      maxAppVer, "screen": "1920x1080 1.0x", "timezone": "Europe/Moscow",
	}
	if err := send(6, map[string]any{"deviceId": deviceID, "userAgent": ua}); err != nil {
		return "", fmt.Errorf("max ws init: %w", err)
	}
	for {
		_ = conn.SetReadDeadline(time.Now().Add(20 * time.Second))
		var m map[string]any
		if err := conn.ReadJSON(&m); err != nil {
			return "", fmt.Errorf("max ws read: %w", err)
		}
		cmd, _ := m["cmd"].(float64)
		if cmd == 0 {
			continue
		}
		if cmd == 3 {
			return "", fmt.Errorf("max ws error: %v", m["payload"])
		}
		if cmd != 1 {
			continue
		}
		op, _ := m["opcode"].(float64)
		switch int64(op) {
		case 6:
			if err := send(19, map[string]any{
				"token": accessToken, "interactive": true,
				"chatsCount": 0, "chatsSync": 0, "contactsSync": 0,
				"presenceSync": 0, "draftsSync": 0,
			}); err != nil {
				return "", fmt.Errorf("max ws login: %w", err)
			}
		case 19:
			if err := send(158, map[string]any{}); err != nil {
				return "", fmt.Errorf("max ws 158: %w", err)
			}
		case 158:
			p, _ := m["payload"].(map[string]any)
			if tok, _ := p["token"].(string); tok != "" {
				return tok, nil
			}
			return "", errors.New("max ws 158: no payload.token")
		}
		if err := ctx.Err(); err != nil {
			return "", err
		}
	}
}

func uuidv4() string {
	var b [16]byte
	_, _ = rand.Read(b[:])
	b[6] = b[6]&0x0f | 0x40
	b[8] = b[8]&0x3f | 0x80
	return fmt.Sprintf("%08x-%04x-%04x-%04x-%012x",
		b[0:4], b[4:6], b[6:8], b[8:10], b[10:16])
}

func conversationID(m map[string]any) string {
	if s := firstString(m, "conversationId", "conversation_id"); s != "" {
		return s
	}
	if r, ok := m["response"].(map[string]any); ok {
		if s := firstString(r, "conversationId", "conversation_id"); s != "" {
			return s
		}
	}
	return ""
}
