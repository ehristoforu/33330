package server

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/config"
)

func TestAdminRateLimitsFailedAuth(t *testing.T) {
	a := &Admin{Token: []byte("secret"), Cfg: &config.ServerConfig{}}
	h := a.Handler()
	for i := 0; i < 20; i++ {
		req := httptest.NewRequest(http.MethodGet, "/admin/info", nil)
		req.Header.Set("Authorization", "Bearer wrong")
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusNotFound {
			t.Fatalf("attempt %d: code=%d", i, rec.Code)
		}
	}
	req := httptest.NewRequest(http.MethodGet, "/admin/info", nil)
	req.Header.Set("Authorization", "Bearer wrong")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429, got %d", rec.Code)
	}
}

func TestVersionMatchesFormat(t *testing.T) {
	if len(Version) != 5 || Version[1] != '.' || Version[3] != '.' {
		t.Fatalf("version %q must be X.Y.Z", Version)
	}
}

func TestAdminLinkProtocolAndValidation(t *testing.T) {
	cfg := &config.ServerConfig{PublicHost: "srv.example", Listen: "0.0.0.0:56000", RawListen: "0.0.0.0:56003"}
	a := &Admin{Token: []byte("secret"), Cfg: cfg, Start: time.Now()}
	h := a.Handler()
	req := httptest.NewRequest(http.MethodGet, "/admin/link?password=pw&protocol=openflux&method=webrtc", nil)
	req.Header.Set("Authorization", "Bearer secret")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("code=%d body=%s", rec.Code, rec.Body.String())
	}
	if !contains(rec.Body.String(), `"protocol":"openflux"`) || !contains(rec.Body.String(), `"method":"webrtc"`) {
		t.Fatalf("response: %s", rec.Body.String())
	}
	req = httptest.NewRequest(http.MethodGet, "/admin/link?password=pw&protocol=nope", nil)
	req.Header.Set("Authorization", "Bearer secret")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
}

func TestAccessAllowsProtocolMethod(t *testing.T) {
	acc := &config.Access{Protocols: []string{config.ProtocolQWDTT, config.ProtocolCSQTT}, Methods: []string{config.MethodRaw}}
	if !AccessAllows(acc, config.ProtocolQWDTT, config.MethodRaw) {
		t.Fatal("allowed combination rejected")
	}
	if AccessAllows(acc, config.ProtocolDNSTT, config.MethodRaw) {
		t.Fatal("disallowed protocol accepted")
	}
	if AccessAllows(acc, config.ProtocolQWDTT, config.MethodDTLS) {
		t.Fatal("disallowed method accepted")
	}
	if !AccessAllows(&config.Access{}, config.ProtocolMRTT, config.MethodWG) {
		t.Fatal("empty restrictions must allow all")
	}
}

func contains(s, sub string) bool {
	return len(s) >= len(sub) && (s == sub || len(sub) == 0 || indexOf(s, sub) >= 0)
}

func indexOf(s, sub string) int {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return i
		}
	}
	return -1
}
