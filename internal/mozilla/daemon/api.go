package daemon

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

const apiTokenHeader = "X-Framecraft-Token"

const maxJSONBody = 1 << 20

type APIError struct {
	Error string `json:"error"`
}

type APIServer struct {
	d     *Daemon
	token string
	srv   *http.Server
	ln    net.Listener
}

func StartAPI(d *Daemon, addr, token string) (*APIServer, error) {
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return nil, err
	}
	a := &APIServer{d: d, token: token, ln: ln}
	mux := http.NewServeMux()
	a.routes(mux)
	a.srv = &http.Server{
		Handler:           a.guard(mux),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		WriteTimeout:      150 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	go func() {
		if err := a.srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			logx.Warn("API server stopped err=%s", logx.Err(err))
		}
	}()
	logx.Info("API listening on %s", ln.Addr().String())
	return a, nil
}

func (a *APIServer) Addr() string {
	if a == nil || a.ln == nil {
		return ""
	}
	return a.ln.Addr().String()
}

func (a *APIServer) Close() {
	if a == nil || a.srv == nil {
		return
	}
	_ = a.srv.Close()
}

func (a *APIServer) guard(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/health" && a.token != "" {
			got := r.Header.Get(apiTokenHeader)
			if subtle.ConstantTimeCompare([]byte(got), []byte(a.token)) != 1 {
				writeError(w, http.StatusUnauthorized, errors.New("invalid API token"))
				return
			}
		}
		next.ServeHTTP(w, r)
	})
}

func (a *APIServer) routes(mux *http.ServeMux) {
	mux.HandleFunc("GET /health", a.health)
	mux.HandleFunc("GET /state", a.state)
	mux.HandleFunc("POST /config", a.updateConfig)
	mux.HandleFunc("GET /servers", a.servers)
	mux.HandleFunc("POST /servers/refresh", a.refreshServers)
	mux.HandleFunc("POST /proxy/connect", a.connect)
	mux.HandleFunc("POST /proxy/disconnect", a.disconnect)
	mux.HandleFunc("POST /network", a.network)
	mux.HandleFunc("POST /accounts/activate", a.activateAccount)
	mux.HandleFunc("POST /accounts/remove", a.removeAccount)
	mux.HandleFunc("POST /accounts/enabled", a.setAccountEnabled)
	mux.HandleFunc("POST /accounts/order", a.setAccountOrder)
	mux.HandleFunc("POST /quota/refresh", a.refreshQuota)
	mux.HandleFunc("POST /signin/start", a.signInStart)
	mux.HandleFunc("POST /signin/browser", a.signInBrowser)
	mux.HandleFunc("GET /signin/status", a.signInStatus)
	mux.HandleFunc("POST /signin/answer", a.signInAnswer)
	mux.HandleFunc("POST /signin/cancel", a.signInCancel)
	mux.HandleFunc("POST /shutdown", a.shutdown)
}

func (d *Daemon) Done() <-chan struct{} {
	return d.stop
}

func (a *APIServer) health(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *APIServer) state(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) updateConfig(w http.ResponseWriter, r *http.Request) {
	var patch SettingsPatch
	if err := decodeJSON(r, &patch); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	if err := a.d.UpdateSettings(patch); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) servers(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, a.d.serverListView())
}

func (a *APIServer) refreshServers(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := contextWithTimeout(r, 45*time.Second)
	defer cancel()
	_, err := a.d.refreshLocations(ctx, true)
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.serverListView())
}

func (a *APIServer) connect(w http.ResponseWriter, r *http.Request) {
	timeout := 90 * time.Second
	var req ConnectRequest
	if r.Body != nil {
		dec := json.NewDecoder(io.LimitReader(r.Body, maxJSONBody))
		if err := dec.Decode(&req); err == nil && req.TimeoutSeconds > 0 {
			timeout = time.Duration(req.TimeoutSeconds) * time.Second
		}
	}
	ctx, cancel := contextWithTimeout(r, timeout)
	defer cancel()
	if err := a.d.Connect(ctx); err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) disconnect(w http.ResponseWriter, r *http.Request) {
	a.d.Disconnect()
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) network(w http.ResponseWriter, r *http.Request) {
	var req NetworkRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	a.d.NetworkChanged(req.Connected, req.DNSServers)
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) activateAccount(w http.ResponseWriter, r *http.Request) {
	var req AccountIDRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	if err := a.d.activateAccount(strings.TrimSpace(req.ID)); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) removeAccount(w http.ResponseWriter, r *http.Request) {
	var req AccountIDRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	if err := a.d.removeAccount(strings.TrimSpace(req.ID)); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) setAccountEnabled(w http.ResponseWriter, r *http.Request) {
	var req AccountEnabledRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	if err := a.d.setAccountEnabled(strings.TrimSpace(req.ID), req.Enabled); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) setAccountOrder(w http.ResponseWriter, r *http.Request) {
	var req AccountOrderRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	if err := a.d.setAccountOrder(req.IDs); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) refreshQuota(w http.ResponseWriter, r *http.Request) {
	var req QuotaRefreshRequest
	if r.Body != nil {
		_ = decodeJSON(r, &req)
	}
	ctx, cancel := contextWithTimeout(r, 45*time.Second)
	defer cancel()
	done := make(chan error, 1)
	go func() { done <- a.d.refreshAccountUsage(strings.TrimSpace(req.ID), true) }()
	select {
	case err := <-done:
		if err != nil {
			writeError(w, http.StatusBadGateway, err)
			return
		}
	case <-ctx.Done():
		writeError(w, http.StatusGatewayTimeout, ctx.Err())
		return
	}
	writeJSON(w, http.StatusOK, a.d.stateView())
}

func (a *APIServer) shutdown(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	go func() {
		time.Sleep(50 * time.Millisecond)
		a.d.Close()
	}()
}

func contextWithTimeout(_ *http.Request, timeout time.Duration) (context.Context, context.CancelFunc) {
	return context.WithTimeout(context.Background(), timeout)
}

func decodeJSON(r *http.Request, dst any) error {
	if r.Body == nil {
		return errors.New("request body is required")
	}
	dec := json.NewDecoder(io.LimitReader(r.Body, maxJSONBody))
	if err := dec.Decode(dst); err != nil {
		if errors.Is(err, io.EOF) {
			return errors.New("request body is required")
		}
		return err
	}
	return nil
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(value); err != nil {
		logx.Warn("writing API response failed err=%s", logx.Err(err))
	}
}

func writeError(w http.ResponseWriter, status int, err error) {
	message := "unknown error"
	if err != nil {
		message = logx.Err(err)
	}
	writeJSON(w, status, APIError{Error: message})
}
