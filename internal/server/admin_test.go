package server

import (
	"net/http"
	"net/http/httptest"
	"testing"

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
