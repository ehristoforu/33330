package provider

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"

	"github.com/unitt/unitt/internal/turn"
)

const (
	maxAPIKey   = "CNHIJPLGDIHBABABA"
	maxOrigin   = "https://web.max.ru"
	maxCallsAPI = "https://calls.okcdn.ru/fb.do"
)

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
	sessionKey, err := okAnonymLoginWithKey(ctx, maxCallsAPI, maxAPIKey, map[string]any{
		"auth_token":     inv.MAXToken,
		"client_type":    "SDK_JS",
		"client_version": 1.1,
		"device_id":      deviceID,
		"version":        3,
	})
	if err != nil {
		return turn.Credentials{}, err
	}
	convID := randomID()
	payload, _ := json.Marshal(map[string]any{"is_video": false, "chat_id": group})
	q := url.Values{}
	q.Set("method", "vchat.startConversation")
	q.Set("format", "JSON")
	q.Set("application_key", maxAPIKey)
	q.Set("session_key", sessionKey)
	q.Set("conversationId", convID)
	q.Set("isVideo", "false")
	q.Set("protocolVersion", "5")
	q.Set("payload", string(payload))
	q.Set("createJoinLink", "true")
	var start map[string]any
	// MAX often answers VCHAT_DETAILED_ERROR here; a local conversation id is
	// still accepted by getConversationParams, so the error is not fatal.
	_ = postFormJSON(ctx, maxCallsAPI+"?"+q.Encode(), nil, &start)
	if s := conversationID(start); s != "" {
		convID = s
	}

	q = url.Values{}
	q.Set("method", "vchat.getConversationParams")
	q.Set("format", "JSON")
	q.Set("application_key", maxAPIKey)
	q.Set("session_key", sessionKey)
	q.Set("conversationId", convID)
	q.Set("protocolVersion", "5")
	var params map[string]any
	if err := postFormJSON(ctx, maxCallsAPI+"?"+q.Encode(), nil, &params); err != nil {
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
