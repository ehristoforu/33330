package accounts

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/securefile"
)

// Candidate returns the account to try next, skipping ids in tried. The
// active account is preferred while it is usable; otherwise the first
// usable account in priority order is returned.
func (m *Manager) Candidate(tried map[string]bool) (Account, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	now := m.now()
	if acc, ok := m.accounts[m.active]; ok && !tried[m.active] && m.usableLocked(acc, now) {
		return *acc, nil
	}
	for _, id := range m.order {
		acc := m.accounts[id]
		if !tried[id] && m.usableLocked(acc, now) {
			return *acc, nil
		}
	}
	// None is ready: the last share of an account set aside at the switch
	// threshold, so no quota is left unused.
	for _, id := range m.order {
		acc := m.accounts[id]
		if !tried[id] && leftAtThreshold(acc) {
			return *acc, nil
		}
	}
	return Account{}, m.noUsableLocked()
}

// otherUsableLocked reports whether an account other than id can take
// over now.
func (m *Manager) otherUsableLocked(id string, now time.Time) bool {
	for _, other := range m.order {
		if other != id && m.usableLocked(m.accounts[other], now) {
			return true
		}
	}
	return false
}

// leftAtThreshold reports whether acc was set aside at the switch
// threshold with quota still left.
func leftAtThreshold(acc *Account) bool {
	return acc.Status == StatusReserved && acc.ReasonCode == ReasonQuotaThreshold &&
		acc.Usage != nil && !acc.Usage.Unlimited && acc.Usage.RemainingBytes > 0
}

// Activate makes id the active account and marks it ready.
func (m *Manager) Activate(id string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[id]
	if !ok {
		return fmt.Errorf("unknown account %s", id)
	}
	return m.activateLocked(id, acc)
}

// Resume makes id the active account again after it was set aside at the
// switch threshold with quota left, for when no other account could take
// over after all. Any other account is left as it is and resumed is false,
// so a spent or failing account never looks usable.
func (m *Manager) Resume(id string) (resumed bool, err error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[id]
	if !ok || !leftAtThreshold(acc) {
		return false, nil
	}
	return true, m.activateLocked(id, acc)
}

// SettleActive makes the first ready account in priority order the active
// one when there is none, or the active one is not ready (spent, failing,
// signed out), and reports the account it made active. Nothing is asked of
// Mozilla and no account's state changes: an account just added, the only
// one or after the others stopped working, shows as the one in use at
// once, and the next connection takes its pass.
func (m *Manager) SettleActive() (Account, bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if acc, ok := m.accounts[m.active]; ok && acc.Status == StatusReady {
		return Account{}, false, nil
	}
	for _, id := range m.order {
		acc := m.accounts[id]
		if acc.Status == StatusReady && acc.Reason == "" {
			if err := m.activateLocked(id, acc); err != nil {
				return Account{}, false, err
			}
			return *acc, true, nil
		}
	}
	return Account{}, false, nil
}

func (m *Manager) activateLocked(id string, acc *Account) error {
	if acc.Status != StatusReady || acc.Reason != "" || !acc.RetryAt.IsZero() {
		acc.Status, acc.Reason, acc.RetryAt = StatusReady, "", time.Time{}
		acc.ReasonCode, acc.ReasonDetail = "", ""
		if err := m.store.SaveState(*acc); err != nil {
			return err
		}
	}
	if m.active == id {
		return nil
	}
	m.active = id
	data, err := json.MarshalIndent(managerState{ActiveAccount: id}, "", "  ")
	if err != nil {
		return err
	}
	return securefile.WritePrivate(m.statePath, append(data, '\n'))
}

func (m *Manager) usableLocked(acc *Account, now time.Time) bool {
	switch acc.Status {
	case StatusReady:
		return true
	case StatusReserved, StatusUnavailable:
		return !acc.RetryAt.IsZero() && !now.Before(acc.RetryAt)
	default:
		return false
	}
}

func (m *Manager) noUsableLocked() *NoUsableAccountError {
	err := &NoUsableAccountError{}
	counts := map[Status]int{}
	for _, id := range m.order {
		acc := m.accounts[id]
		counts[acc.Status]++
		if (acc.Status == StatusReserved || acc.Status == StatusUnavailable) && !acc.RetryAt.IsZero() {
			if err.RetryAt.IsZero() || acc.RetryAt.Before(err.RetryAt) {
				err.RetryAt = acc.RetryAt
			}
		}
	}
	if len(m.order) == 0 {
		err.Summary = "no enabled accounts"
		return err
	}
	var parts []string
	for _, status := range []Status{StatusReserved, StatusUnavailable, StatusReauthRequired, StatusReady} {
		if counts[status] > 0 {
			parts = append(parts, fmt.Sprintf("%d %s", counts[status], status))
		}
	}
	err.Summary = strings.Join(parts, ", ")
	return err
}
