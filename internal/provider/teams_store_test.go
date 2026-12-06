package provider

import (
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/unitt/unitt/internal/turn"
)

func teamsTempStore(t *testing.T) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), "teams.json")
	t.Setenv("UNITT_TEAMS_CACHE", p)
	return p
}

// Креды живут почти весь срок, но запись, оставшаяся «на проверке» с прошлого
// запуска, ни одного потока не подняла — её выбрасываем.
func TestTeamsStorePendingLifecycle(t *testing.T) {
	path := teamsTempStore(t)
	now := time.Now()
	creds := turn.Credentials{Username: "u", Password: "p", URLs: []string{"turn:1.2.3.4:3478"}}

	saveTeamsToStore(creds, now.Add(8*time.Hour))
	if fi, err := os.Stat(path); err != nil || fi.Mode().Perm() != 0o600 {
		t.Fatalf("файл кэша: err=%v mode=%v", err, fi.Mode().Perm())
	}

	// Пометка «на проверке» не снята — значит креды не подтверждены.
	if _, _, ok := teamsFromStore(now); ok {
		t.Fatal("непроверенные креды приняты")
	}
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatal("непроверенная запись не удалена")
	}

	// Свежая запись: берём, ставим пометку, подтверждаем.
	saveTeamsToStore(creds, now.Add(8*time.Hour))
	ConfirmTeams()
	got, expires, ok := teamsFromStore(now)
	if !ok || got.Username != "u" || expires.Before(now.Add(7*time.Hour)) {
		t.Fatalf("креды не взяты: ok=%v expires=%v", ok, expires)
	}
	// Повторное чтение в том же процессе: запись снова на проверке.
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
