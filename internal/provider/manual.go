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
	if len(urls) == 0 {
		return turn.Credentials{}, errors.New("manual: no turn urls")
	}
	return turn.Credentials{Username: inv.TurnUser, Password: inv.TurnPass, URLs: urls}, nil
}
