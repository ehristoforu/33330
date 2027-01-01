package accounts

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/fxa"
	"github.com/framecraft/framecraft/internal/mozilla/securefile"
)

// Add stores a newly signed-in account. When an account with the same
// email already exists, its credentials are replaced, it becomes ready
// again, and created is false.
func (s *Store) Add(email string, creds *fxa.SavedTokens, now time.Time) (acc Account, created bool, err error) {
	if creds == nil || creds.RefreshToken == "" {
		return Account{}, false, errors.New("a refresh token is required to store an account")
	}
	existing, err := s.List()
	if err != nil {
		return Account{}, false, err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	email = strings.TrimSpace(email)
	if email != "" {
		for _, candidate := range existing {
			if strings.EqualFold(candidate.Email, email) {
				candidate.Status, candidate.Reason, candidate.RetryAt = StatusReady, "", time.Time{}
				candidate.ReasonCode, candidate.ReasonDetail = "", ""
				if err := s.writeCredentialsLocked(candidate.ID, creds); err != nil {
					return Account{}, false, err
				}
				return candidate, false, s.writeAccountLocked(candidate)
			}
		}
	}
	id, err := newID()
	if err != nil {
		return Account{}, false, err
	}
	acc = Account{ID: id, Email: email, AddedAt: now, Status: StatusReady}
	if err := securefile.EnsurePrivateDir(filepath.Join(s.dir, id)); err != nil {
		return Account{}, false, err
	}
	if err := s.writeCredentialsLocked(id, creds); err != nil {
		return Account{}, false, err
	}
	if err := s.writeAccountLocked(acc); err != nil {
		return Account{}, false, err
	}
	return acc, true, nil
}

// Remove deletes an account and its credentials.
func (s *Store) Remove(id string) error {
	if err := validID(id); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return os.RemoveAll(filepath.Join(s.dir, id))
}

func (s *Store) readAccountLocked(id string) (Account, error) {
	if err := validID(id); err != nil {
		return Account{}, err
	}
	data, err := os.ReadFile(filepath.Join(s.dir, id, accountFileName))
	if err != nil {
		return Account{}, err
	}
	var acc Account
	if err := json.Unmarshal(data, &acc); err != nil {
		return Account{}, fmt.Errorf("parsing account %s: %w", id, err)
	}
	if acc.ID != id {
		return Account{}, fmt.Errorf("account file in %s names id %q", id, acc.ID)
	}
	if acc.Status == "" {
		acc.Status = StatusReady
	}
	switch acc.ReasonCode {
	case ReasonSignInConfirm, ReasonSignInFailed, ReasonSignInWait, ReasonSignInRetry:
		acc.Status = StatusReauthRequired
		acc.ReasonCode, acc.Reason, acc.ReasonDetail = ReasonSignInRequired, "Guardian account sign-in required", ""
		acc.RetryAt = time.Time{}
	}
	return acc, nil
}

func (s *Store) writeAccountLocked(acc Account) error {
	if err := validID(acc.ID); err != nil {
		return err
	}
	data, err := json.MarshalIndent(acc, "", "  ")
	if err != nil {
		return err
	}
	return securefile.WritePrivate(filepath.Join(s.dir, acc.ID, accountFileName), append(data, '\n'))
}

// writeCredentialsLocked replaces the tokens and keeps the stored password.
func (s *Store) writeCredentialsLocked(id string, creds *fxa.SavedTokens) error {
	file := credentialsFile{SavedTokens: *creds}
	if old, err := s.readCredentialsFileLocked(id); err == nil {
		file.Password = old.Password
	}
	return s.writeCredentialsFileLocked(id, file)
}

func newID() (string, error) {
	var b [6]byte
	if _, err := rand.Read(b[:]); err != nil {
		return "", err
	}
	return hex.EncodeToString(b[:]), nil
}

// validID rejects ids that could escape the store directory.
func validID(id string) error {
	if id == "" || strings.ContainsAny(id, `/\.:`) {
		return fmt.Errorf("invalid account id %q", id)
	}
	return nil
}
