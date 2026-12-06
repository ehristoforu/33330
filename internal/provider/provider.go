// Package provider turns an invite (call link, room, account token) into TURN
// credentials.
package provider

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strings"

	"github.com/unitt/unitt/internal/turn"
)

func jsonUnmarshal(b []byte, v any) error { return json.Unmarshal(b, v) }

var (
	ErrNeedAccount = errors.New("provider: account login required")
	ErrDisabled    = errors.New("provider: anonymous access disabled by service")
	ErrNoTURN      = errors.New("provider: no TURN servers in response")
)

type Invite struct {
	Raw       string
	Provider  string
	VKToken   string
	MAXToken  string
	MAXGroup  string
	JitsiRoom string
	DeviceID  string
	Nickname  string
	// Manual TURN fallback.
	TurnURLs []string
	TurnUser string
	TurnPass string
}

type Provider interface {
	Name() string
	Credentials(ctx context.Context, inv Invite) (turn.Credentials, error)
}

type Registry struct {
	m map[string]Provider
}

func NewRegistry() *Registry {
	r := &Registry{m: make(map[string]Provider)}
	r.Register(VK{})
	r.Register(VKAnon{})
	r.Register(Teams{})
	r.Register(OK{})
	r.Register(MAX{})
	r.Register(Jitsi{})
	r.Register(Manual{})
	return r
}

func (r *Registry) Register(p Provider) { r.m[p.Name()] = p }

func (r *Registry) Get(name string) (Provider, bool) {
	p, ok := r.m[strings.ToLower(name)]
	return p, ok
}

func (r *Registry) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	p, ok := r.Get(inv.Provider)
	if !ok {
		return turn.Credentials{}, fmt.Errorf("provider: unknown %q", inv.Provider)
	}
	return p.Credentials(ctx, inv)
}

var httpClient = &http.Client{}

func do(req *http.Request) (*http.Response, error) {
	req.Header.Set("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
	req.Header.Set("Accept-Language", "en-US,en;q=0.9")
	return httpClient.Do(req)
}

// ParseTurn extracts credentials from the many shapes returned by providers.
func ParseTurn(v any) (turn.Credentials, error) {
	switch x := v.(type) {
	case []any:
		for _, it := range x {
			if c, err := ParseTurn(it); err == nil {
				return c, nil
			}
		}
	case map[string]any:
		if ts, ok := x["turn_server"]; ok {
			if c, err := ParseTurn(ts); err == nil {
				return c, nil
			}
		}
		if ts, ok := x["turn_servers"]; ok {
			if c, err := ParseTurn(ts); err == nil {
				return c, nil
			}
		}
		if ts, ok := x["iceServers"]; ok {
			if c, err := ParseTurn(ts); err == nil {
				return c, nil
			}
		}
		user := firstString(x, "username", "user")
		pass := firstString(x, "credential", "password", "pass")
		var urls []string
		for _, k := range []string{"urls", "url", "uri"} {
			switch u := x[k].(type) {
			case string:
				urls = append(urls, u)
			case []any:
				for _, it := range u {
					if s, ok := it.(string); ok {
						urls = append(urls, s)
					}
				}
			}
		}
		if user != "" && pass != "" && len(urls) > 0 {
			return turn.Credentials{Username: user, Password: pass, URLs: urls}, nil
		}
	}
	return turn.Credentials{}, ErrNoTURN
}

func firstString(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if s, ok := m[k].(string); ok && s != "" {
			return s
		}
	}
	return ""
}

func normalizeVKInvite(s string) string {
	s = strings.TrimSpace(strings.Trim(s, "\"'[]"))
	if i := strings.Index(s, "/call/join/"); i >= 0 {
		s = s[i+len("/call/join/"):]
	}
	if i := strings.IndexAny(s, "?#"); i >= 0 {
		s = s[:i]
	}
	return strings.Trim(s, "/")
}

func normalizeOKInvite(s string) string {
	s = strings.TrimSpace(s)
	if i := strings.Index(s, "/joincall/"); i >= 0 {
		s = s[i+len("/joincall/"):]
	}
	if i := strings.IndexAny(s, "?#"); i >= 0 {
		s = s[:i]
	}
	return strings.Trim(s, "/")
}
