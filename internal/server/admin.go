package server

import (
	"crypto/subtle"
	"encoding/json"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/link"
)

type Admin struct {
	Store *Store
	Token []byte
	Cfg   *config.ServerConfig
	Start time.Time

	failMu sync.Mutex
	fails  map[string]adminFail
}

type adminFail struct {
	count int
	until time.Time
}

func (a *Admin) Handler() http.Handler {
	a.failMu.Lock()
	if a.fails == nil {
		a.fails = map[string]adminFail{}
	}
	a.failMu.Unlock()
	mux := http.NewServeMux()
	mux.HandleFunc("/admin/info", a.auth(a.info))
	mux.HandleFunc("/admin/access", a.auth(a.access))
	mux.HandleFunc("/admin/access/update", a.auth(a.update))
	mux.HandleFunc("/admin/access/delete", a.auth(a.delete))
	mux.HandleFunc("/admin/link", a.auth(a.link))
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte("ok"))
	})
	return mux
}

func (a *Admin) auth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ip, _, _ := net.SplitHostPort(r.RemoteAddr)
		if ip == "" {
			ip = r.RemoteAddr
		}
		if a.tooManyFailures(ip) {
			http.Error(w, "too many requests", http.StatusTooManyRequests)
			return
		}
		h := r.Header.Get("Authorization")
		tok := strings.TrimPrefix(h, "Bearer ")
		if len(a.Token) == 0 || subtle.ConstantTimeCompare([]byte(tok), a.Token) != 1 {
			a.recordFailure(ip)
			http.NotFound(w, r)
			return
		}
		a.clearFailures(ip)
		next(w, r)
	}
}

// Лимит только на неудачные попытки, чтобы деплой из приложения не блокировался.
func (a *Admin) tooManyFailures(ip string) bool {
	a.failMu.Lock()
	defer a.failMu.Unlock()
	f, ok := a.fails[ip]
	return ok && f.count >= 20 && time.Now().Before(f.until)
}

func (a *Admin) recordFailure(ip string) {
	a.failMu.Lock()
	defer a.failMu.Unlock()
	now := time.Now()
	f, ok := a.fails[ip]
	if !ok || now.After(f.until) {
		a.fails[ip] = adminFail{count: 1, until: now.Add(time.Minute)}
		return
	}
	f.count++
	a.fails[ip] = f
}

func (a *Admin) clearFailures(ip string) {
	a.failMu.Lock()
	delete(a.fails, ip)
	a.failMu.Unlock()
}

func (a *Admin) info(w http.ResponseWriter, r *http.Request) {
	acc := a.Store.Access()
	devices := 0
	for _, x := range acc {
		devices += len(x.Devices)
	}
	writeJSON(w, map[string]any{
		"engine":       "unitt-server",
		"version":      Version,
		"uptimeSec":    int(time.Since(a.Start).Seconds()),
		"listen":       a.Cfg.Listen,
		"rawListen":    a.Cfg.RawListen,
		"subnet":       a.Cfg.Subnet,
		"accessCount":  len(acc),
		"deviceCount":  devices,
		"diagKey":      a.Cfg.DiagKey,
		"publicHost":   a.Cfg.PublicHost,
		"tun":          a.Cfg.TunName,
		"obfsCompat":   a.Cfg.ObfsCompat,
		"capabilities": []string{"probe", "deploy"},
	})
}

func (a *Admin) access(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		writeJSON(w, map[string]any{"access": a.Store.Access()})
	case http.MethodPost:
		var in config.Access
		if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		if in.Password == "" {
			http.Error(w, "password required", 400)
			return
		}
		if in.ID == "" {
			in.ID = "a" + time.Now().Format("150405")
		}
		if in.Devices == nil {
			in.Devices = map[string]config.Device{}
		}
		if err := a.Store.Add(&in); err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		writeJSON(w, in)
	default:
		http.Error(w, "method", 405)
	}
}

func (a *Admin) update(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method", 405)
		return
	}
	var in struct {
		ID         string `json:"id"`
		Label      string `json:"label"`
		Disabled   *bool  `json:"disabled"`
		ExpiresAt  *int64 `json:"expiresAt"`
		MaxDevices *int   `json:"maxDevices"`
		AddDays    int    `json:"addDays"`
	}
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		http.Error(w, err.Error(), 400)
		return
	}
	if err := a.Store.Update(in.ID, func(x *config.Access) {
		if in.Label != "" {
			x.Label = in.Label
		}
		if in.Disabled != nil {
			x.Disabled = *in.Disabled
		}
		if in.ExpiresAt != nil {
			x.ExpiresAt = *in.ExpiresAt
		}
		if in.MaxDevices != nil {
			x.MaxDevices = *in.MaxDevices
		}
		if in.AddDays > 0 {
			x.ExpiresAt = time.Now().Add(time.Duration(in.AddDays) * 24 * time.Hour).Unix()
		}
	}); err != nil {
		http.Error(w, err.Error(), 404)
		return
	}
	writeJSON(w, map[string]any{"ok": true})
}

func (a *Admin) delete(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method", 405)
		return
	}
	var in struct {
		ID string `json:"id"`
	}
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		http.Error(w, err.Error(), 400)
		return
	}
	if err := a.Store.Remove(in.ID); err != nil {
		http.Error(w, err.Error(), 404)
		return
	}
	writeJSON(w, map[string]any{"ok": true})
}

func (a *Admin) link(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	host := q.Get("host")
	if host == "" {
		host = a.Cfg.PublicHost
	}
	if host == "" {
		host = "127.0.0.1"
	}
	p := config.Profile{
		Name:     q.Get("name"),
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderVK,
		Invite:   q.Get("invite"),
		Mode:     config.ModeRaw,
		Server: config.Server{
			Host:     host,
			Port:     config.ParsePort(q.Get("port"), 56000),
			RawPort:  config.ParsePort(q.Get("raw"), 56003),
			Password: q.Get("password"),
		},
	}
	p.Defaults()
	s, err := link.Encode(p, q.Get("encPass"))
	if err != nil {
		http.Error(w, err.Error(), 500)
		return
	}
	writeJSON(w, map[string]any{"uri": s})
}

func writeJSON(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(v)
}

func LoadToken(path string) ([]byte, error) {
	if path == "" {
		return nil, nil
	}
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	return []byte(strings.TrimSpace(string(b))), nil
}

var Version = "0.2.0"
