package daemon

import (
	"sort"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
)

func (d *Daemon) accountViews() []AccountView {
	list, err := d.store.List()
	if err != nil {
		return []AccountView{}
	}
	byID := make(map[string]accounts.Account, len(list))
	for _, acc := range list {
		byID[acc.ID] = acc
	}
	enabled := make(map[string]bool)
	order := d.config().Accounts.Order
	for _, ref := range order {
		enabled[ref.ID] = ref.Enabled
	}
	activeID := ""
	if acc, ok := d.mgr.Active(); ok {
		activeID = acc.ID
	}
	now := time.Now()
	views := make([]AccountView, 0, len(list))
	seen := make(map[string]bool, len(list))
	appendAccount := func(acc accounts.Account) {
		if seen[acc.ID] {
			return
		}
		seen[acc.ID] = true
		acc = acc.AfterReset(now)
		views = append(views, accountView(acc, acc.ID == activeID, enabled[acc.ID], now))
	}
	for _, ref := range order {
		if acc, ok := byID[ref.ID]; ok {
			appendAccount(acc)
		}
	}
	rest := make([]accounts.Account, 0, len(list))
	for _, acc := range list {
		if !seen[acc.ID] {
			rest = append(rest, acc)
		}
	}
	sort.SliceStable(rest, func(i, j int) bool { return rest[i].AddedAt.Before(rest[j].AddedAt) })
	for _, acc := range rest {
		appendAccount(acc)
	}
	return views
}

func accountView(acc accounts.Account, active, enabled bool, now time.Time) AccountView {
	view := AccountView{
		ID:         acc.ID,
		Email:      acc.Email,
		Label:      acc.Label,
		Name:       acc.Name(),
		Status:     string(acc.Status),
		Reason:     acc.Reason,
		ReasonCode: acc.ReasonCode,
		Active:     active,
		Enabled:    enabled,
		AddedAt:    acc.AddedAt.Format(time.RFC3339),
		RetryAt:    formatTime(acc.RetryAt),
		Usage:      usageViewFromAccount(acc.Usage),
		DeviceID:   acc.DeviceID,
	}
	if acc.Status == accounts.StatusReserved && !acc.RetryAt.IsZero() && now.Before(acc.RetryAt) {
		view.Status = string(accounts.StatusReserved)
	}
	return view
}

func usageViewFromAccount(u *accounts.Usage) *UsageView {
	if u == nil {
		return nil
	}
	view := &UsageView{
		Unlimited:      u.Unlimited,
		LimitBytes:     u.LimitBytes,
		RemainingBytes: u.RemainingBytes,
		UsedBytes:      u.UsedBytes(),
		ResetAt:        formatTime(u.ResetAt),
		CheckedAt:      formatTime(u.CheckedAt),
	}
	if !u.Unlimited && u.LimitBytes > 0 {
		used := u.UsedBytes()
		if used < 0 {
			used = 0
		}
		view.UsedPercent = float64(used) * 100 / float64(u.LimitBytes)
	}
	return view
}

func formatTime(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.UTC().Format(time.RFC3339)
}
