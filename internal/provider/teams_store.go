package provider

// Кэш кредов VK Teams на диске: ядро перезапускается при каждом
// переподключении, и без него каждый раз регистрировались бы новые гости.
// Файл лежит в HOME приложения (его выставляет Android), права 0600.

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/turn"
)

type teamsStored struct {
	Username  string
	Password  string
	URLs      []string
	Realm     string
	ExpiresAt time.Time
	Pending   bool `json:",omitempty"`
}

var (
	teamsStoreMu sync.Mutex
	teamsStorePk bool
)

func teamsCachePath() string {
	if p := os.Getenv("UNITT_TEAMS_CACHE"); p != "" {
		return p
	}
	home, err := os.UserHomeDir()
	if err != nil || home == "" {
		return ""
	}
	return filepath.Join(home, "teams_creds.json")
}

func readTeamsStored() (teamsStored, bool) {
	path := teamsCachePath()
	if path == "" {
		return teamsStored{}, false
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return teamsStored{}, false
	}
	var e teamsStored
	if json.Unmarshal(raw, &e) != nil || e.Username == "" || e.Password == "" {
		return teamsStored{}, false
	}
	return e, true
}

func writeTeamsStored(e teamsStored) {
	path := teamsCachePath()
	if path == "" {
		return
	}
	raw, err := json.Marshal(e)
	if err != nil {
		return
	}
	tmp, err := os.CreateTemp(filepath.Dir(path), "teams-*.tmp")
	if err != nil {
		return
	}
	name := tmp.Name()
	defer os.Remove(name)
	if err := tmp.Chmod(0o600); err != nil {
		tmp.Close()
		return
	}
	_, err = tmp.Write(raw)
	if closeErr := tmp.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return
	}
	_ = os.Rename(name, path)
}

// teamsFromStore берёт креды с диска, если до конца срока больше teamsReuseMinLeft.
// Запись, оставшаяся «на проверке» с прошлого запуска, ни одного потока не
// подняла — её выбрасываем и регистрируем нового гостя.
func teamsFromStore(now time.Time) (turn.Credentials, time.Time, bool) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	e, ok := readTeamsStored()
	if !ok || !now.Add(teamsReuseMinLeft).Before(e.ExpiresAt) {
		return turn.Credentials{}, time.Time{}, false
	}
	if e.Pending {
		_ = os.Remove(teamsCachePath())
		return turn.Credentials{}, time.Time{}, false
	}
	e.Pending = true
	writeTeamsStored(e)
	teamsStorePk = true
	return turn.Credentials{Username: e.Username, Password: e.Password, URLs: e.URLs, Realm: e.Realm}, e.ExpiresAt, true
}

func saveTeamsToStore(creds turn.Credentials, expires time.Time) {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	writeTeamsStored(teamsStored{
		Username:  creds.Username,
		Password:  creds.Password,
		URLs:      creds.URLs,
		Realm:     creds.Realm,
		ExpiresAt: expires,
		Pending:   true,
	})
	teamsStorePk = true
}

// ConfirmTeams снимает пометку «на проверке»: на этих кредах поднялся канал.
func ConfirmTeams() {
	teamsStoreMu.Lock()
	defer teamsStoreMu.Unlock()
	if !teamsStorePk {
		return
	}
	e, ok := readTeamsStored()
	if !ok || !e.Pending {
		teamsStorePk = false
		return
	}
	e.Pending = false
	writeTeamsStored(e)
	teamsStorePk = false
}
