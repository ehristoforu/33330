package main

import (
	"bytes"
	"context"
	"errors"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestSanitizeError(t *testing.T) {
	if got := sanitizeError(nil, "secret"); got != "" {
		t.Fatalf("sanitizeError(nil) = %q", got)
	}
	if got := sanitizeError(errors.New(" failed with secret here "), "secret"); got != "failed with *** here" {
		t.Fatalf("sanitizeError redaction = %q", got)
	}
	long := strings.Repeat("я", maxErrorChars+10)
	got := sanitizeError(errors.New(long), "")
	if len([]rune(got)) != maxErrorChars {
		t.Fatalf("sanitizeError length = %d, want %d", len([]rune(got)), maxErrorChars)
	}
}

func TestExchangeTimeoutAndClamp(t *testing.T) {
	if got := exchangeTimeout(1); got != 2*time.Second {
		t.Fatalf("exchangeTimeout(1) = %v", got)
	}
	if got := exchangeTimeout(6); got != 2*time.Second {
		t.Fatalf("exchangeTimeout(6) = %v", got)
	}
	if got := exchangeTimeout(12); got != 4*time.Second {
		t.Fatalf("exchangeTimeout(12) = %v", got)
	}
	if got := clampFlag(0, 1, 10); got != 1 {
		t.Fatalf("clampFlag low = %d", got)
	}
	if got := clampFlag(5, 1, 10); got != 5 {
		t.Fatalf("clampFlag middle = %d", got)
	}
	if got := clampFlag(20, 1, 10); got != 10 {
		t.Fatalf("clampFlag high = %d", got)
	}
}

func TestColdStartRetry(t *testing.T) {
	coldStartRetryBudget.Store(1)
	if !claimColdStartRetry() {
		t.Fatal("first cold start claim failed")
	}
	if claimColdStartRetry() {
		t.Fatal("second cold start claim succeeded")
	}
	if !coldStartRetryable(context.DeadlineExceeded) {
		t.Fatal("deadline exceeded not retryable")
	}
	if coldStartRetryable(context.Canceled) || coldStartRetryable(errors.New("other")) {
		t.Fatal("non-deadline error marked retryable")
	}
}

func TestEmitResult(t *testing.T) {
	var buf bytes.Buffer
	var mu sync.Mutex
	res := checkResult{Index: 3, OK: true, Ping: 42}
	if err := emitResult(&buf, &mu, res); err != nil {
		t.Fatal(err)
	}
	if got := strings.TrimSpace(buf.String()); got != `{"index":3,"ok":true,"ping":42}` {
		t.Fatalf("emitResult = %q", got)
	}
	failing := failingWriter{}
	if err := emitResult(failing, &mu, res); err == nil {
		t.Fatal("emitResult ignored writer error")
	}
}

type failingWriter struct{}

func (failingWriter) Write([]byte) (int, error) { return 0, errors.New("write failed") }
