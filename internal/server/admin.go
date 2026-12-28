package server

import (
	"crypto/subtle"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/link"
)

type Admin struct {
	Store     *Store
	Token     []byte
	Cfg       *config.ServerConfig
	Start     time.Time
	OnRestart func()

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
	mux.HandleFunc("/admin/access/reset-devices", a.auth(a.resetDevices))
	mux.HandleFunc("/admin/access/remove-device", a.auth(a.removeDevice))
	mux.HandleFunc("/admin/link", a.auth(a.link))
	mux.HandleFunc("/admin/logs", a.auth(a.logs))
	mux.HandleFunc("/admin/stats", a.auth(a.stats))
	mux.HandleFunc("/admin/config", a.auth(a.config))
	mux.HandleFunc("/admin/restart", a.auth(a.restart))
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
		"engine":       "framecraft-server",
		"version":      Version,
		"uptimeSec":    int(time.Since(a.Start).Seconds()),
		"listen":       a.Cfg.Listen,
		"rawListen":    a.Cfg.RawListen,
		"dtlsListen":   a.Cfg.DTLSListen,
		"subnet":       a.Cfg.Subnet,
		"accessCount":  len(acc),
		"deviceCount":  devices,
		"diagKey":      a.Cfg.DiagKey,
		"publicHost":   a.Cfg.PublicHost,
		"tun":          a.Cfg.TunName,
		"obfsCompat":   a.Cfg.ObfsCompat,
		"protocols":    SupportedProtocols(),
		"methods":      SupportedMethods(),
		"capabilities": []string{"probe", "deploy", "protocols", "methods", "logs", "stats", "restart"},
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
			in.ID = fmt.Sprintf("a%d", time.Now().UnixNano())
		}
		methods, err := normalizeList(in.Methods, NormalizeMethod)
		if err != nil {
			http.Error(w, "methods: "+err.Error(), 400)
			return
		}
		protocols, err := normalizeList(in.Protocols, NormalizeProtocol)
		if err != nil {
			http.Error(w, "protocols: "+err.Error(), 400)
			return
		}
		in.Methods = methods
		in.Protocols = protocols
		if in.Devices == nil {
			in.Devices = map[string]config.Device{}
		}
		if err := a.Store.Add(&in); err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		Logf("info", "access added id=%s protocols=%v methods=%v", in.ID, in.Protocols, in.Methods)
		writeJSON(w, in)
	default:
		http.Error(w, "method", 405)
	}
}

func normalizeList(in []string, norm func(string) (string, bool)) ([]string, error) {
	out := make([]string, 0, len(in))
	for _, v := range in {
		v = strings.TrimSpace(v)
		if v == "" {
			continue
		}
		n, ok := norm(v)
		if !ok {
			return nil, &unknownValue{v}
		}
		out = append(out, n)
	}
	if len(out) == 0 {
		return nil, nil
	}
	return out, nil
}

type unknownValue struct{ v string }

func (e *unknownValue) Error() string { return "unknown value " + e.v }

func (a *Admin) update(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method", 405)
		return
	}
	var in struct {
		ID         string    `json:"id"`
		Label      string    `json:"label"`
		Password   string    `json:"password"`
		Disabled   *bool     `json:"disabled"`
		ExpiresAt  *int64    `json:"expiresAt"`
		MaxDevices *int      `json:"maxDevices"`
		AddDays    int       `json:"addDays"`
		UpBytes    *int64    `json:"upBytes"`
		DownBytes  *int64    `json:"downBytes"`
		Protocols  *[]string `json:"protocols"`
		Methods    *[]string `json:"methods"`
	}
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		http.Error(w, err.Error(), 400)
		return
	}
	var protoNorm, methNorm []string
	var err error
	if in.Protocols != nil {
		protoNorm, err = normalizeList(*in.Protocols, NormalizeProtocol)
		if err != nil {
			http.Error(w, "protocols: "+err.Error(), 400)
			return
		}
	}
	if in.Methods != nil {
		methNorm, err = normalizeList(*in.Methods, NormalizeMethod)
		if err != nil {
			http.Error(w, "methods: "+err.Error(), 400)
			return
		}
	}
	if err := a.Store.Update(in.ID, func(x *config.Access) {
		if in.Label != "" {
			x.Label = in.Label
		}
		if in.Password != "" {
			x.Password = in.Password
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
		if in.UpBytes != nil {
			x.UpBytes = *in.UpBytes
		}
		if in.DownBytes != nil {
			x.DownBytes = *in.DownBytes
		}
		if in.Protocols != nil {
			x.Protocols = protoNorm
		}
		if in.Methods != nil {
			x.Methods = methNorm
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

func (a *Admin) resetDevices(w http.ResponseWriter, r *http.Request) {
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
	if err := a.Store.ResetDevices(in.ID); err != nil {
		http.Error(w, err.Error(), 404)
		return
	}
	writeJSON(w, map[string]any{"ok": true})
}

func (a *Admin) removeDevice(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method", 405)
		return
	}
	var in struct {
		ID       string `json:"id"`
		DeviceID string `json:"deviceId"`
	}
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		http.Error(w, err.Error(), 400)
		return
	}
	if err := a.Store.RemoveDevice(in.ID, in.DeviceID); err != nil {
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
	protocol, ok := NormalizeProtocol(q.Get("protocol"))
	if !ok {
		http.Error(w, "unknown protocol", 400)
		return
	}
	methodRaw := q.Get("method")
	if methodRaw == "" {
		methodRaw = link.DefaultMethod(protocol)
	}
	method, ok := NormalizeMethod(methodRaw)
	if !ok {
		http.Error(w, "unknown method", 400)
		return
	}
	mode := q.Get("mode")
	if mode == "" {
		switch method {
		case config.MethodDTLS:
			mode = config.ModeDTLS
		case config.MethodSocks:
			mode = config.ModeSocks
		default:
			mode = config.ModeRaw
		}
	}
	p := config.Profile{
		Name:          q.Get("name"),
		Protocol:      protocol,
		Method:        method,
		Carrier:       q.Get("carrier"),
		Provider:      q.Get("provider"),
		AuthMode:      q.Get("authMode"),
		Invite:        q.Get("invite"),
		Mode:          mode,
		Obfs:          q.Get("obfs"),
		WrapSalt:      q.Get("wrapSalt"),
		Transport:     q.Get("transport"),
		Workers:       atoiDefault(q.Get("workers"), 9),
		VKAccessToken: q.Get("vkToken"),
		Server: config.Server{
			Host:     host,
			Port:     config.ParsePort(q.Get("port"), 56000),
			RawPort:  config.ParsePort(firstNonEmpty(q.Get("rawPort"), q.Get("raw")), 56003),
			Password: firstNonEmpty(q.Get("password"), q.Get("pass")),
			Name:     q.Get("serverName"),
		},
	}
	if p.Carrier == "" {
		p.Carrier = config.CarrierDirect
	}
	if p.Provider == "" {
		p.Provider = config.ProviderManual
	}
	p.Defaults()
	s, err := link.Encode(p, q.Get("encPass"))
	if err != nil {
		http.Error(w, err.Error(), 500)
		return
	}
	Logf("info", "link issued protocol=%s method=%s mode=%s", protocol, method, p.Mode)
	writeJSON(w, map[string]any{"uri": s, "protocol": protocol, "method": method})
}

func (a *Admin) logs(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		http.Error(w, "method", 405)
		return
	}
	q := r.URL.Query()
	limit := atoiDefault(q.Get("limit"), 200)
	writeJSON(w, map[string]any{"logs": Logs().Recent(limit, q.Get("level"))})
}

func (a *Admin) stats(w http.ResponseWriter, r *http.Request) {
	acc := a.Store.Access()
	var up, down int64
	devices := 0
	for _, x := range acc {
		up += x.UpBytes
		down += x.DownBytes
		devices += len(x.Devices)
	}
	writeJSON(w, map[string]any{
		"uptimeSec":   int(time.Since(a.Start).Seconds()),
		"accessCount": len(acc),
		"deviceCount": devices,
		"upBytes":     up,
		"downBytes":   down,
		"version":     Version,
	})
}

func (a *Admin) config(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		http.Error(w, "method", 405)
		return
	}
	writeJSON(w, map[string]any{
		"name":       a.Cfg.Name,
		"publicHost": a.Cfg.PublicHost,
		"listen":     a.Cfg.Listen,
		"rawListen":  a.Cfg.RawListen,
		"dtlsListen": a.Cfg.DTLSListen,
		"adminPort":  config.ParsePort(a.Cfg.AdminListen, 56002),
		"subnet":     a.Cfg.Subnet,
		"dns":        a.Cfg.DNS,
		"mtu":        a.Cfg.MTU,
		"protocols":  SupportedProtocols(),
		"methods":    SupportedMethods(),
	})
}

func (a *Admin) restart(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method", 405)
		return
	}
	Logf("info", "restart requested via admin api")
	writeJSON(w, map[string]any{"ok": true})
	if a.OnRestart != nil {
		go func() {
			time.Sleep(200 * time.Millisecond)
			a.OnRestart()
		}()
	}
}

func firstNonEmpty(v ...string) string {
	for _, s := range v {
		if s != "" {
			return s
		}
	}
	return ""
}

func atoiDefault(s string, def int) int {
	if s == "" {
		return def
	}
	n := config.ParsePort(s, def)
	return n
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

var Version = "0.3.0"
