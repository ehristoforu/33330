package carrier

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"github.com/unitt/unitt/internal/config"
)

// roomChannel is the common shape of the collaborative-editor carriers.
//
// The providers encode tunnel bytes inside their own message types. This file
// implements the wire envelopes used by the projects this one is based on. The
// authentication/session bootstrap differs per provider; for Yandex/Mail.ru it
// is expected to be supplied as room.URL (a ready WebSocket relay URL) plus a
// token. Room channels are marked experimental in docs/CARRIERS.md.
type roomChannel struct {
	kind    string
	conn    *websocket.Conn
	mu      sync.Mutex
	writeMu sync.Mutex
	in      chan []byte
	closed  chan struct{}
	once    sync.Once
	cursor  int
}

func dialRoom(ctx context.Context, p config.Profile) (Channel, error) {
	raw := p.Room.URL
	if raw == "" {
		raw = p.Invite
	}
	if raw == "" {
		return nil, errors.New("room: room URL is required")
	}
	if p.Carrier == config.CarrierTelemost {
		return nil, errors.New("room: telemost conferencing is not a tunnel transport (use turn/direct/webrtc profiles)")
	}
	u, err := url.Parse(raw)
	if err != nil {
		return nil, err
	}
	if u.Scheme == "http" {
		u.Scheme = "ws"
	}
	if u.Scheme == "https" {
		u.Scheme = "wss"
	}
	if u.Scheme != "ws" && u.Scheme != "wss" {
		return nil, fmt.Errorf("room: unsupported scheme %q", u.Scheme)
	}
	d := websocket.Dialer{HandshakeTimeout: 15 * time.Second}
	conn, _, err := d.DialContext(ctx, u.String(), nil)
	if err != nil {
		return nil, err
	}
	r := &roomChannel{
		kind:   p.Carrier,
		conn:   conn,
		in:     make(chan []byte, 256),
		closed: make(chan struct{}),
	}
	go r.readLoop()
	return r, nil
}

func (r *roomChannel) readLoop() {
	for {
		_, msg, err := r.conn.ReadMessage()
		if err != nil {
			r.once.Do(func() { close(r.closed) })
			return
		}
		if b := r.decode(msg); b != nil {
			select {
			case r.in <- b:
			default:
			}
		}
	}
}

var cursorRe = regexp.MustCompile(`"cursor"\s*:\s*"[^;]*;([^"]+)"`)

func (r *roomChannel) decode(msg []byte) []byte {
	switch r.kind {
	case config.CarrierBoards, config.CarrierYadocs, config.CarrierMailru, config.CarrierVolga:
		if m := cursorRe.FindSubmatch(msg); len(m) == 2 {
			return b64d(string(m[1]))
		}
		var v struct {
			Cursor string `json:"cursor"`
			Value  string `json:"value"`
			Data   string `json:"data"`
		}
		if json.Unmarshal(msg, &v) == nil {
			if v.Cursor != "" {
				if i := strings.Index(v.Cursor, ";"); i >= 0 {
					return b64d(v.Cursor[i+1:])
				}
			}
			if v.Value != "" {
				return b64d(v.Value)
			}
			if v.Data != "" {
				return b64d(v.Data)
			}
		}
	case config.CarrierCups:
		var v struct {
			Row    int64 `json:"row"`
			Column int64 `json:"column"`
		}
		if json.Unmarshal(msg, &v) == nil && v.Row != 0 {
			return unCups(v.Row, v.Column)
		}
	case config.CarrierAvito:
		var v struct {
			Op []string `json:"op"`
		}
		if json.Unmarshal(msg, &v) == nil && len(v.Op) > 0 {
			return b64d(v.Op[0])
		}
	}
	// Generic Unitt relay: {"d":"<base64>"}.
	var g struct {
		D string `json:"d"`
	}
	if json.Unmarshal(msg, &g) == nil && g.D != "" {
		return b64d(g.D)
	}
	return nil
}

func (r *roomChannel) encode(p []byte) ([]byte, error) {
	enc := base64.StdEncoding.EncodeToString(p)
	switch r.kind {
	case config.CarrierBoards, config.CarrierYadocs, config.CarrierVolga:
		// Yandex expects the first number to equal the binary length.
		return json.Marshal(map[string]any{
			"type":   "cursor",
			"cursor": fmt.Sprintf("%d;%s", len(p), enc),
		})
	case config.CarrierMailru:
		return json.Marshal(map[string]any{
			"type":    "message",
			"message": map[string]any{"type": "cursor", "cursor": "18;" + enc},
		})
	case config.CarrierCups:
		row, col := cups(p)
		return json.Marshal(map[string]any{
			"method": "shared_editor_change_cursors",
			"params": map[string]any{"row": row, "column": col},
		})
	case config.CarrierAvito:
		return json.Marshal(map[string]any{
			"a": "op", "op": []string{enc},
		})
	}
	return json.Marshal(map[string]any{"d": enc})
}

func (r *roomChannel) Send(_ context.Context, p []byte) error {
	msg, err := r.encode(p)
	if err != nil {
		return err
	}
	r.writeMu.Lock()
	defer r.writeMu.Unlock()
	return r.conn.WriteMessage(websocket.TextMessage, msg)
}

func (r *roomChannel) Recv(ctx context.Context) ([]byte, error) {
	select {
	case b := <-r.in:
		return b, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-r.closed:
		return nil, errors.New("room: closed")
	}
}

func (r *roomChannel) Close() error {
	r.once.Do(func() { close(r.closed) })
	return r.conn.Close()
}

func b64d(s string) []byte {
	b, err := base64.StdEncoding.DecodeString(s)
	if err != nil {
		b, err = base64.RawURLEncoding.DecodeString(s)
	}
	if err != nil {
		return nil
	}
	return b
}

// Cups packs 2-byte chunks into 48-bit integers that Centrifugo can carry as
// float64 without loss (mirrors cups.online's cursor protocol).
const bytesPerNumber = 6

func cups(p []byte) (int64, int64) {
	var nums []int64
	for i := 0; i < len(p); i += bytesPerNumber {
		end := i + bytesPerNumber
		if end > len(p) {
			end = len(p)
		}
		var v int64
		for _, c := range p[i:end] {
			v = v<<8 | int64(c)
		}
		nums = append(nums, v)
	}
	var row, col int64
	for i := 0; i < len(nums) && i < 2; i++ {
		if i == 0 {
			row = nums[i]
		} else {
			col = nums[i]
		}
	}
	return row, col
}

func unCups(row, col int64) []byte {
	var out []byte
	for _, v := range []int64{row, col} {
		var b [bytesPerNumber]byte
		for i := bytesPerNumber - 1; i >= 0; i-- {
			b[i] = byte(v)
			v >>= 8
		}
		out = append(out, b[:]...)
	}
	return out
}
