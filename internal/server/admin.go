package server

import (
	"crypto/subtle"
	"encoding/json"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/link"
)

type Admin struct {
	Store *Store
	Token []byte
	Cfg   *config.ServerConfig
	Start time.Time
}

func (a *Admin) Handler() http.Handler {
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
		h := r.Header.Get("Authorization")
		tok := strings.TrimPrefix(h, "Bearer ")
		if len(a.Token) == 0 || subtle.ConstantTimeCompare([]byte(tok), a.Token) != 1 {
			http.NotFound(w, r)
			return
		}
		next(w, r)
	}
}

func (a *Admin) info(w http.ResponseWriter, r *http.Request) {
	acc := a.Store.Access()
	devices := 0
	for _, x := range acc {
		devices += len(x.Devices)
	}
	writeJSON(w, map[string]any{
		"engine":         "unitt-server",
		"version":        Version,
		"uptimeSec":      int(time.Since(a.Start).Seconds()),
		"listen":         a.Cfg.Listen,
		"rawListen":      a.Cfg.RawListen,
		"subnet":         a.Cfg.Subnet,
		"accessCount":    len(acc),
		"deviceCount":    devices,
		"diagKey":        a.Cfg.DiagKey,
		"publicHost":     a.Cfg.PublicHost,
		"tun":            a.Cfg.TunName,
		"obfsCompat":     a.Cfg.ObfsCompat,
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
			RawPort:  config.ParsePort(q.Get("raw"), 56001),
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

const Version = "0.1.0"
