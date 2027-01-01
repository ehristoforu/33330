package accounts

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"sync"
	"time"
)

const (
	// unknownResetRetry is how long an account whose quota reset time is
	// unknown (or already past) stays reserved before it is checked again.
	unknownResetRetry = time.Hour
)

// ErrNoUsableAccount signals that every enabled account is reserved,
// rejected, or waiting for a new sign-in.
var ErrNoUsableAccount = errors.New("no usable account")

// NoUsableAccountError reports why no account can be used and when the
// earliest one may become usable again.
type NoUsableAccountError struct {
	// RetryAt is the earliest time an account may be usable again; zero
	// when every account needs a new sign-in.
	RetryAt time.Time
	Summary string
}

func (e *NoUsableAccountError) Error() string {
	msg := "no usable account"
	if e.Summary != "" {
		msg += ": " + e.Summary
	}
	if !e.RetryAt.IsZero() {
		msg += fmt.Sprintf("; earliest retry %s", e.RetryAt.Format(time.RFC3339))
	}
	return msg
}

func (e *NoUsableAccountError) Unwrap() error { return ErrNoUsableAccount }

// Policy decides when an account has used enough of its quota.
type Policy struct {
	// ThresholdPercent is the used share of the limit at which the next
	// account takes over.
	ThresholdPercent float64
}

// ThresholdReached reports whether usage passed the switch threshold.
// Unlimited accounts and unknown usage never reach it.
func (p Policy) ThresholdReached(u *Usage) bool {
	if u == nil || u.Unlimited || u.LimitBytes <= 0 {
		return false
	}
	return float64(u.UsedBytes()) >= float64(u.LimitBytes)*p.ThresholdPercent/100
}

// Manager tracks the enabled accounts in priority order and the active
// account. The active account stays active until it becomes unusable, even
// when an account with a higher priority becomes usable again.
type Manager struct {
	mu        sync.Mutex
	store     *Store
	policy    Policy
	order     []string
	accounts  map[string]*Account
	active    string
	statePath string
	now       func() time.Time
}

type managerState struct {
	ActiveAccount string `json:"active_account"`
}

// NewManager loads the accounts named in order (highest priority first)
// and the persisted active account from statePath.
func NewManager(store *Store, order []string, policy Policy, statePath string) (*Manager, error) {
	m := &Manager{
		store:     store,
		policy:    policy,
		accounts:  make(map[string]*Account, len(order)),
		statePath: statePath,
		now:       time.Now,
	}
	for _, id := range order {
		acc, err := store.Get(id)
		if err != nil {
			return nil, fmt.Errorf("loading account %s: %w", id, err)
		}
		m.accounts[id] = &acc
		m.order = append(m.order, id)
	}
	if data, err := os.ReadFile(statePath); err == nil {
		var state managerState
		if json.Unmarshal(data, &state) == nil {
			if _, ok := m.accounts[state.ActiveAccount]; ok {
				m.active = state.ActiveAccount
			}
		}
	}
	return m, nil
}

// Policy returns the switching policy.
func (m *Manager) Policy() Policy {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.policy
}

// SetPolicy replaces the switching policy for future usage observations.
func (m *Manager) SetPolicy(policy Policy) {
	m.mu.Lock()
	m.policy = policy
	m.mu.Unlock()
}

// Reload replaces the enabled accounts with order (highest priority first),
// re-reading their records from the store. The active account stays active
// while it is still enabled; otherwise no account is active until the next
// Candidate/Activate.
func (m *Manager) Reload(order []string) error {
	loaded := make(map[string]*Account, len(order))
	for _, id := range order {
		acc, err := m.store.Get(id)
		if err != nil {
			return fmt.Errorf("loading account %s: %w", id, err)
		}
		loaded[id] = &acc
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	m.order = append([]string(nil), order...)
	m.accounts = loaded
	if _, ok := loaded[m.active]; !ok {
		m.active = ""
	}
	return nil
}

// Len returns the number of enabled accounts.
func (m *Manager) Len() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	return len(m.order)
}

// Accounts returns a snapshot of the enabled accounts in priority order.
func (m *Manager) Accounts() []Account {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make([]Account, 0, len(m.order))
	for _, id := range m.order {
		out = append(out, *m.accounts[id])
	}
	return out
}

// Active returns the active account, if one was activated.
func (m *Manager) Active() (Account, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	acc, ok := m.accounts[m.active]
	if !ok {
		return Account{}, false
	}
	return *acc, true
}
