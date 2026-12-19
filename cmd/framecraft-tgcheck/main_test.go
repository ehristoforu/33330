package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestDecodeSecretHexRawAndTrimmed(t *testing.T) {
	const hexSecret = "000102030405060708090a0b0c0d0e0f10"
	for _, input := range []string{hexSecret, hexSecret + "!!!;;;", hexSecret + "   "} {
		got, err := decodeSecret(input)
		if err != nil {
			t.Fatalf("decodeSecret(%q) error: %v", input, err)
		}
		want := make([]byte, 17)
		for i := range want {
			want[i] = byte(i)
		}
		if !bytes.Equal(got, want) {
			t.Fatalf("decodeSecret(%q) = %x, want %x", input, got, want)
		}
	}
}

func TestDecodeSecretBase64Variants(t *testing.T) {
	raw := []byte{0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0a}
	cases := map[string]string{
		"rawurl": base64.RawURLEncoding.EncodeToString(raw),
		"url":    base64.URLEncoding.EncodeToString(raw),
		"rawstd": base64.RawStdEncoding.EncodeToString(raw),
		"std":    base64.StdEncoding.EncodeToString(raw),
	}
	for name, input := range cases {
		got, err := decodeSecret(input)
		if err != nil {
			t.Fatalf("%s: decodeSecret(%q) error: %v", name, input, err)
		}
		if !bytes.Equal(got, raw) {
			t.Fatalf("%s: got %x, want %x", name, got, raw)
		}
	}
}

func TestDecodeSecretRejectsInvalidWithoutLeakingInput(t *testing.T) {
	const secret = "%%%@%%@"
	_, err := decodeSecret(secret)
	if err == nil {
		t.Fatal("expected error")
	}
	if strings.Contains(err.Error(), secret) {
		t.Fatalf("error leaks input: %v", err)
	}
}

func TestRunChecksEmitsResultsAndNeverSecrets(t *testing.T) {
	const secret = "00112233445566778899aabbccddeeff"
	input := strings.Join([]string{
		`{"index":0,"server":"a.example","port":443,"secret":"` + secret + `"}`,
		`{"index":1,"server":"b.example","port":8443,"secret":"` + secret + `"}`,
		`{"index":2,"server":"c.example","port":443,"secret":"` + secret + `"}`,
		`{"index":3,"server":"","port":443,"secret":"` + secret + `"}`,
	}, "\n") + "\n"

	var buf bytes.Buffer
	var calls atomic.Int32
	check := func(ctx context.Context, server string, port int, gotSecret string, timeoutSec int) (int64, error) {
		calls.Add(1)
		if gotSecret != secret {
			t.Errorf("secret passed through mismatch")
		}
		switch server {
		case "a.example":
			return 42, nil
		case "b.example":
			return 0, errors.New("dial failed: " + gotSecret)
		default:
			time.Sleep(5 * time.Millisecond)
			return 77, nil
		}
	}

	if err := runChecks(context.Background(), strings.NewReader(input), &buf, 2, 5, check); err != nil {
		t.Fatalf("runChecks: %v", err)
	}
	if calls.Load() != 3 {
		t.Fatalf("calls = %d, want 3 (invalid job skipped)", calls.Load())
	}
	if strings.Contains(buf.String(), secret) {
		t.Fatalf("output leaks secret: %s", buf.String())
	}

	results := map[int]checkResult{}
	for _, line := range strings.Split(strings.TrimSpace(buf.String()), "\n") {
		var res checkResult
		if err := json.Unmarshal([]byte(line), &res); err != nil {
			t.Fatalf("bad output line %q: %v", line, err)
		}
		results[res.Index] = res
	}
	if len(results) != 4 {
		t.Fatalf("results = %d, want 4", len(results))
	}
	if !results[0].OK || results[0].Ping != 42 {
		t.Fatalf("index 0 = %+v", results[0])
	}
	if results[1].OK || results[1].Error == "" || strings.Contains(results[1].Error, secret) {
		t.Fatalf("index 1 = %+v", results[1])
	}
	if !results[2].OK || results[2].Ping != 77 {
		t.Fatalf("index 2 = %+v", results[2])
	}
	if results[3].OK || results[3].Error != invalidProxyReason {
		t.Fatalf("index 3 = %+v", results[3])
	}
}

func TestRunChecksRespectsTimeoutContext(t *testing.T) {
	input := `{"index":0,"server":"a.example","port":443,"secret":"00112233445566778899aabbccddeeff"}` + "\n"
	var buf bytes.Buffer
	check := func(ctx context.Context, server string, port int, secret string, timeoutSec int) (int64, error) {
		<-ctx.Done()
		return 0, ctx.Err()
	}
	parent, cancel := context.WithTimeout(context.Background(), 30*time.Millisecond)
	defer cancel()
	err := runChecks(parent, strings.NewReader(input), &buf, 1, 3, check)
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("err = %v, want DeadlineExceeded", err)
	}
}

func TestRunChecksRejectsMalformedInput(t *testing.T) {
	var buf bytes.Buffer
	err := runChecks(context.Background(), strings.NewReader("not json\n"), &buf, 1, 5, checkProxy)
	if err == nil {
		t.Fatal("expected error")
	}
	if strings.Contains(err.Error(), "not json") {
		t.Fatalf("error leaks input line: %v", err)
	}
}

func TestCheckProxyReportsCancelledContext(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	_, err := checkProxy(ctx, "127.0.0.1", 1, "000102030405060708090a0b0c0d0e0f", 5)
	if err == nil {
		t.Fatal("cancelled context reported as working proxy")
	}
}
