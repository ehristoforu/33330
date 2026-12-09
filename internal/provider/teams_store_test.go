package provider

import (
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/turn"
)

func teamsTempStore(t *testing.T) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), "teams.json")
	t.Setenv("FRAMECRAFT_TEAMS_CACHE", p)
	return p
}

func TestTeamsStorePendingLifecycle(t *testing.T) {
	path := teamsTempStore(t)
	now := time.Now()
	creds := turn.Credentials{Username: "u", Password: "p", URLs: []string{"turn:1.2.3.4:3478"}}

	saveTeamsToStore(creds, now.Add(8*time.Hour))
	if fi, err := os.Stat(path); err != nil || fi.Mode().Perm() != 0o600 {
		t.Fatalf("файл кэша: err=%v mode=%v", err, fi.Mode().Perm())
	}

	if _, _, ok := teamsFromStore(now); ok {
		t.Fatal("непроверенные креды приняты")
	}
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatal("непроверенная запись не удалена")
	}

	saveTeamsToStore(creds, now.Add(8*time.Hour))
	ConfirmTeams()
	got, expires, ok := teamsFromStore(now)
	if !ok || got.Username != "u" || expires.Before(now.Add(7*time.Hour)) {
		t.Fatalf("креды не взяты: ok=%v expires=%v", ok, expires)
	}
	if _, _, ok := teamsFromStore(now); ok {
		t.Fatal("запись выдана дважды без подтверждения")
	}
}

func TestTeamsStoreSkipsExpiring(t *testing.T) {
	teamsTempStore(t)
	now := time.Now()
	saveTeamsToStore(turn.Credentials{Username: "u", Password: "p"}, now.Add(10*time.Minute))
	ConfirmTeams()
	if _, _, ok := teamsFromStore(now); ok {
		t.Fatal("креды с малым остатком срока приняты")
	}
}
