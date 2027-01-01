package accounts

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/fxa"
)

// SaveState stores the fields the account manager owns (status, reason,
// retry time, usage) and keeps the rest of the record as it is on disk.
// The manager holds copies loaded at start; saving a whole copy would
// erase what others wrote since, such as the device record, which then
// made every start register a new "FrameCraft Guardian" entry.
func (s *Store) SaveState(acc Account) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, err := s.readAccountLocked(acc.ID)
	if err != nil {
		return err
	}
	changed := current.Status != acc.Status || current.Reason != acc.Reason ||
		!current.RetryAt.Equal(acc.RetryAt) ||
		current.ReasonCode != acc.ReasonCode || current.ReasonDetail != acc.ReasonDetail ||
		usageChangedMaterially(current.Usage, acc.Usage)
	if !changed && !usageCheckStale(current.Usage, acc.Usage) {
		// Only the usage reading's timestamp moved (the renewal loop's
		// ~8-minute re-read of the same quota): rewriting the file
		// fsynced every cycle wears flash and buys nothing. The stored
		// check time is refreshed at most hourly below.
		return nil
	}
	current.Status, current.Reason, current.RetryAt, current.Usage = acc.Status, acc.Reason, acc.RetryAt, acc.Usage
	current.ReasonCode, current.ReasonDetail = acc.ReasonCode, acc.ReasonDetail
	return s.writeAccountLocked(current)
}

// usageChangedMaterially reports whether next differs from prev in
// anything but CheckedAt.
func usageChangedMaterially(prev, next *Usage) bool {
	if prev == nil || next == nil {
		return (prev == nil) != (next == nil)
	}
	return prev.Unlimited != next.Unlimited || prev.LimitBytes != next.LimitBytes ||
		prev.RemainingBytes != next.RemainingBytes || !prev.ResetAt.Equal(next.ResetAt)
}

// usageCheckStale reports whether the stored reading's CheckedAt is at
// least an hour behind the new one, so an unchanged reading is still
// re-persisted hourly instead of ageing without bound on disk.
func usageCheckStale(stored, next *Usage) bool {
	return stored != nil && next != nil && next.CheckedAt.Sub(stored.CheckedAt) >= time.Hour
}

// SaveDevice stores the account's device record and keeps the rest of the
// record as it is on disk.
func (s *Store) SaveDevice(id, deviceID, deviceToken string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, err := s.readAccountLocked(id)
	if err != nil {
		return err
	}
	current.DeviceID, current.DeviceToken = deviceID, deviceToken
	return s.writeAccountLocked(current)
}

// SaveUsage updates an account's quota without replacing its other fields.
func (s *Store) SaveUsage(id string, usage Usage) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, err := s.readAccountLocked(id)
	if err != nil {
		return err
	}
	if !usageChangedMaterially(current.Usage, &usage) && !usageCheckStale(current.Usage, &usage) {
		return nil
	}
	current.Usage = &usage
	return s.writeAccountLocked(current)
}

// Credentials returns the stored OAuth credentials of an account.
func (s *Store) Credentials(id string) (*fxa.SavedTokens, error) {
	if err := validID(id); err != nil {
		return nil, err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	data, err := os.ReadFile(filepath.Join(s.dir, id, credentialsFileName))
	if err != nil {
		return nil, err
	}
	var creds fxa.SavedTokens
	if err := json.Unmarshal(data, &creds); err != nil {
		return nil, fmt.Errorf("parsing credentials of account %s: %w", id, err)
	}
	if creds.RefreshToken == "" && creds.AccessToken == "" {
		return nil, fmt.Errorf("account %s has no stored credentials", id)
	}
	return &creds, nil
}

// SaveCredentials replaces the stored OAuth credentials of an account.
func (s *Store) SaveCredentials(id string, creds *fxa.SavedTokens) error {
	if err := validID(id); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.writeCredentialsLocked(id, creds)
}
