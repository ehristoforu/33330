package provider

import (
	"encoding/base64"
	"encoding/json"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/turn"
)

// Injected TURN credentials (VK_AUTH_REQUIRED → TURN_CREDS контур, как в qWDTT:
// ядро просит, приложение добывает через WebView/API и отдаёт обратно в stdin).

type injectedCreds struct {
	Username  string
	Password  string
	URLs      []string
	ExpiresAt time.Time
}

var injected = struct {
	sync.RWMutex
	byLink map[string]injectedCreds
}{byLink: make(map[string]injectedCreds)}

const injectedTTL = 9 * time.Minute

func injectKey(link string) string { return strings.TrimSpace(link) }

// InjectTurnCreds stores credentials pushed from the app. Empty fields reject.
func InjectTurnCreds(link, user, pass string, urls []string) {
	link = injectKey(link)
	if link == "" || user == "" || pass == "" || len(urls) == 0 {
		return
	}
	injected.Lock()
	injected.byLink[link] = injectedCreds{Username: user, Password: pass, URLs: urls, ExpiresAt: time.Now().Add(injectedTTL)}
	injected.Unlock()
}

func injectedGet(link string) (turn.Credentials, bool) {
	injected.RLock()
	c, ok := injected.byLink[injectKey(link)]
	injected.RUnlock()
	if !ok || time.Now().After(c.ExpiresAt) {
		return turn.Credentials{}, false
	}
	return turn.Credentials{Username: c.Username, Password: c.Password, URLs: c.URLs}, true
}

// HandleStdinLine принимает строки протокола приложения:
// TURN_CREDS|<link>|<base64 {"u","p","urls"}>, TURN_CREDS|error:...
func HandleStdinLine(line string) {
	line = strings.TrimSpace(line)
	if !strings.HasPrefix(line, "TURN_CREDS|") {
		return
	}
	rest := strings.TrimPrefix(line, "TURN_CREDS|")
	if strings.HasPrefix(rest, "error:") {
		return
	}
	parts := strings.SplitN(rest, "|", 2)
	if len(parts) != 2 {
		return
	}
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(parts[1]))
	if err != nil {
		return
	}
	var p struct {
		User string   `json:"u"`
		Pass string   `json:"p"`
		URLs []string `json:"urls"`
	}
	if err := json.Unmarshal(raw, &p); err != nil {
		return
	}
	InjectTurnCreds(parts[0], p.User, p.Pass, p.URLs)
}
