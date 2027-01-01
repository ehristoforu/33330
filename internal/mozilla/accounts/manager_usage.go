package accounts

import (
	"fmt"
	"time"
)

// ObserveUsage records the quota state of id. When the quota is spent
// (ReasonQuotaExhausted), or the usage reached the switch threshold and
// another account can take over (ReasonQuotaThreshold), the account is
// reserved until its quota reset and reached is true. With no other
// account to switch to, it keeps going to the end of its quota: the
// threshold is there to switch in time, not to stop early. A reserved
// account whose reading has room again (its quota reset) is ready again.
func (m *Manager) ObserveUsage(id string, usage Usage) (reached bool, err error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[id]
	if !ok {
		return false, fmt.Errorf("unknown account %s", id)
	}
	if usage.CheckedAt.IsZero() {
		usage.CheckedAt = m.now()
	}
	acc.Usage = &usage
	switch {
	case !usage.Unlimited && usage.LimitBytes > 0 && usage.RemainingBytes <= 0:
		m.reserveLocked(acc, Why{Code: ReasonQuotaExhausted, Text: "monthly quota exhausted"}, usage.ResetAt)
		reached = true
	case m.policy.ThresholdReached(&usage) && m.otherUsableLocked(id, m.now()):
		m.reserveLocked(acc, Why{Code: ReasonQuotaThreshold, Text: fmt.Sprintf("used %s of %s (switch threshold %g%%)", formatBytes(usage.UsedBytes()), formatBytes(usage.LimitBytes), m.policy.ThresholdPercent)}, usage.ResetAt)
		reached = true
	case acc.Status == StatusReserved && !m.policy.ThresholdReached(&usage):
		acc.Status, acc.Reason, acc.RetryAt = StatusReady, "", time.Time{}
		acc.ReasonCode, acc.ReasonDetail = "", ""
	}
	return reached, m.store.SaveState(*acc)
}

// Reserve marks id as out of quota until resetAt (or a later re-check when
// the reset time is unknown).
func (m *Manager) Reserve(id string, why Why, resetAt time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[id]
	if !ok {
		return fmt.Errorf("unknown account %s", id)
	}
	m.reserveLocked(acc, why, resetAt)
	return m.store.SaveState(*acc)
}

// MarkReauthRequired takes id out of rotation until it is signed in again.
func (m *Manager) MarkReauthRequired(id string, why Why) error {
	return m.mark(id, StatusReauthRequired, why, time.Time{})
}

// MarkUnavailable takes id out of rotation until retryAt.
func (m *Manager) MarkUnavailable(id string, why Why, retryAt time.Time) error {
	return m.mark(id, StatusUnavailable, why, retryAt)
}

func (m *Manager) mark(id string, status Status, why Why, retryAt time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[id]
	if !ok {
		return fmt.Errorf("unknown account %s", id)
	}
	acc.Status, acc.Reason, acc.RetryAt = status, why.Text, retryAt
	acc.ReasonCode, acc.ReasonDetail = why.Code, why.Detail
	return m.store.SaveState(*acc)
}

func (m *Manager) reserveLocked(acc *Account, why Why, resetAt time.Time) {
	now := m.now()
	if resetAt.IsZero() || !resetAt.After(now) {
		resetAt = now.Add(unknownResetRetry)
	}
	acc.Status, acc.Reason, acc.RetryAt = StatusReserved, why.Text, resetAt
	acc.ReasonCode, acc.ReasonDetail = why.Code, why.Detail
}

// Why is the reason an account left the rotation: Text in the operator's
// English (the log, the dashboard), Code for the apps to put in their own
// words, Detail the error it carries, if any.
type Why struct{ Code, Text, Detail string }

// Reason codes (Account.ReasonCode).
const (
	// ReasonQuotaThreshold: the account reached the switch threshold, with
	// quota left, while another account could take over.
	ReasonQuotaThreshold = "quota_threshold"
	// ReasonQuotaExhausted: Mozilla says the month's data is used up (no
	// quota left, or HTTP 429).
	ReasonQuotaExhausted = "quota_exhausted"
	// ReasonSignInRequired: the account must be signed in again.
	ReasonSignInRequired = "signin_required"
	// Older builds stored these reasons for automatic password sign-ins.
	ReasonSignInConfirm = "signin_confirm"
	ReasonSignInFailed  = "signin_failed"
	ReasonSignInWait    = "signin_wait"
	ReasonSignInRetry   = "signin_retry"
	// ReasonNotEntitled: Guardian refused the account.
	ReasonNotEntitled = "not_entitled"
)

func formatBytes(n int64) string {
	const gib = 1 << 30
	return fmt.Sprintf("%.1f GiB", float64(n)/gib)
}
