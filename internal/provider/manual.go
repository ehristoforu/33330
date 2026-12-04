package provider

import (
	"context"
	"errors"
	"strings"

	"github.com/unitt/unitt/internal/turn"
)

// Manual returns user-supplied TURN endpoints.
type Manual struct{}

func (Manual) Name() string { return "manual" }

func (Manual) Credentials(_ context.Context, inv Invite) (turn.Credentials, error) {
	var urls []string
	for _, u := range inv.TurnURLs {
		u = strings.TrimSpace(u)
		if u != "" {
			urls = append(urls, u)
		}
	}
	if len(urls) == 0 && inv.Raw != "" {
		for _, part := range strings.FieldsFunc(inv.Raw, func(r rune) bool {
			return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
		}) {
			part = strings.TrimSpace(part)
			if part != "" {
				if !strings.Contains(part, ":") {
					part = "turn:" + part + ":3478"
				} else if !strings.HasPrefix(part, "turn:") && !strings.HasPrefix(part, "turns:") {
					part = "turn:" + part
				}
				urls = append(urls, part)
			}
		}
	}
	if len(urls) == 0 {
		return turn.Credentials{}, errors.New("manual: no turn urls")
	}
	return turn.Credentials{Username: inv.TurnUser, Password: inv.TurnPass, URLs: urls}, nil
}
