package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"runtime/debug"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/gotd/td/session"
	"github.com/gotd/td/telegram"
	"github.com/gotd/td/telegram/dcs"
)

const (
	testAppID   = 6
	testAppHash = "eb06d4abfb49dc3eeb1aeb98ae0f581e"

	defaultConcurrency = 16
	minConcurrency     = 1
	maxConcurrency     = 50
	defaultTimeoutSec  = 5
	minTimeoutSec      = 3
	maxTimeoutSec      = 30

	dialTimeout        = 3 * time.Second
	maxJobs            = 50_000
	maxLineBytes       = 1 << 20
	maxErrorChars      = 240
	invalidProxyReason = "invalid proxy"
)

var sharedSession = &session.StorageMemory{}

var coldStartRetryBudget atomic.Int32

var checkDNS []string

func newCheckDialer() *net.Dialer {
	d := &net.Dialer{Timeout: dialTimeout}
	servers := append([]string(nil), checkDNS...)
	for _, fallback := range []string{"1.1.1.1", "8.8.8.8"} {
		seen := false
		for _, server := range servers {
			if server == fallback {
				seen = true
				break
			}
		}
		if !seen {
			servers = append(servers, fallback)
		}
	}
	d.Resolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, _, _ string) (net.Conn, error) {
			var lastErr error
			dialer := net.Dialer{Timeout: 2 * time.Second}
			for _, server := range servers {
				addr := server
				if _, _, err := net.SplitHostPort(addr); err != nil {
					addr = net.JoinHostPort(addr, "53")
				}
				conn, err := dialer.DialContext(ctx, "udp", addr)
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			if lastErr == nil {
				lastErr = errors.New("no dns servers")
			}
			return nil, lastErr
		},
	}
	return d
}

type checkJob struct {
	Index  int    `json:"index"`
	Server string `json:"server"`
	Port   int    `json:"port"`
	Secret string `json:"secret"`
}

type checkResult struct {
	Index int    `json:"index"`
	OK    bool   `json:"ok"`
	Ping  int64  `json:"ping"`
	Error string `json:"error,omitempty"`
}

type proxyCheckFunc func(ctx context.Context, server string, port int, secret string, timeoutSec int) (int64, error)

func decodeSecret(s string) ([]byte, error) {
	candidates := []string{s, strings.TrimRight(s, "!@#$%^&*()_+`~[]{}|;:',.<>?/ \t\n\r")}
	for _, c := range candidates {
		if c == "" {
			continue
		}
		if b, err := hex.DecodeString(c); err == nil {
			return b, nil
		}
	}
	for _, c := range candidates {
		if c == "" {
			continue
		}
		for _, enc := range []*base64.Encoding{
			base64.RawURLEncoding,
			base64.URLEncoding,
			base64.RawStdEncoding,
			base64.StdEncoding,
		} {
			if b, err := enc.DecodeString(c); err == nil {
				return b, nil
			}
		}
	}
	return nil, errors.New("unable to decode secret as hex or base64")
}

func exchangeTimeout(timeoutSec int) time.Duration {
	if d := time.Duration(timeoutSec) * time.Second / 3; d > 2*time.Second {
		return d
	}
	return 2 * time.Second
}

func newCheckOptions(resolver dcs.Resolver, timeoutSec int) telegram.Options {
	return telegram.Options{
		Resolver:        resolver,
		SessionStorage:  sharedSession,
		DialTimeout:     dialTimeout,
		ExchangeTimeout: exchangeTimeout(timeoutSec),
		NoUpdates:       true,
		Device:          telegram.DeviceTDesktopWindows(),
	}
}

func sessionEmpty() bool {
	data, err := sharedSession.Bytes(nil)
	return err == nil && len(data) == 0
}

func claimColdStartRetry() bool {
	return coldStartRetryBudget.CompareAndSwap(1, 0)
}

func coldStartRetryable(err error) bool {
	return errors.Is(err, context.DeadlineExceeded)
}

func checkProxy(ctx context.Context, server string, port int, secret string, timeoutSec int) (ping int64, err error) {
	defer func() {
		if r := recover(); r != nil {
			err = fmt.Errorf("panic: %v", r)
			_ = debug.Stack()
		}
	}()

	runOnce := func() (int64, error) {
		addr := net.JoinHostPort(server, fmt.Sprintf("%d", port))

		decodedSecret, err := decodeSecret(secret)
		if err != nil {
			return 0, fmt.Errorf("decode secret: %w", err)
		}

		dialer := newCheckDialer()
		resolver, err := dcs.MTProxy(addr, decodedSecret, dcs.MTProxyOptions{Dial: dialer.DialContext})
		if err != nil {
			return 0, fmt.Errorf("create MTProxy resolver: %w", err)
		}

		client := telegram.NewClient(testAppID, testAppHash, newCheckOptions(resolver, timeoutSec))

		checkCtx, cancel := context.WithTimeout(ctx, time.Duration(timeoutSec)*time.Second)
		defer cancel()

		var pingResult int64
		runErr := client.Run(checkCtx, func(ctx context.Context) error {
			start := time.Now()
			_, apiErr := client.API().HelpGetNearestDC(ctx)
			if apiErr != nil {
				return fmt.Errorf("help.getNearestDC: %w", apiErr)
			}
			pingResult = time.Since(start).Milliseconds()
			return nil
		})
		if runErr != nil {
			return 0, runErr
		}
		if err := checkCtx.Err(); err != nil {
			return 0, err
		}
		return pingResult, nil
	}

	ping, err = runOnce()
	if err != nil && coldStartRetryable(err) && sessionEmpty() && claimColdStartRetry() {
		return runOnce()
	}
	return ping, err
}

func sanitizeError(err error, secret string) string {
	if err == nil {
		return ""
	}
	msg := strings.TrimSpace(err.Error())
	if secret != "" {
		msg = strings.ReplaceAll(msg, secret, "***")
	}
	runes := []rune(msg)
	if len(runes) > maxErrorChars {
		msg = string(runes[:maxErrorChars])
	}
	return msg
}

func emitResult(w io.Writer, mu *sync.Mutex, res checkResult) error {
	data, err := json.Marshal(res)
	if err != nil {
		return err
	}
	data = append(data, '\n')
	mu.Lock()
	defer mu.Unlock()
	_, err = w.Write(data)
	return err
}

func runChecks(parent context.Context, r io.Reader, w io.Writer, concurrency, timeoutSec int, check proxyCheckFunc) error {
	if concurrency < minConcurrency {
		concurrency = minConcurrency
	}
	if concurrency > maxConcurrency {
		concurrency = maxConcurrency
	}
	if timeoutSec < minTimeoutSec {
		timeoutSec = minTimeoutSec
	}
	if timeoutSec > maxTimeoutSec {
		timeoutSec = maxTimeoutSec
	}

	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 64*1024), maxLineBytes)

	var jobs []checkJob
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" {
			continue
		}
		if len(jobs) >= maxJobs {
			return fmt.Errorf("too many jobs, max %d", maxJobs)
		}
		var job checkJob
		if err := json.Unmarshal([]byte(line), &job); err != nil {
			return fmt.Errorf("invalid input line %d", len(jobs)+1)
		}
		jobs = append(jobs, job)
	}
	if err := scanner.Err(); err != nil {
		return fmt.Errorf("read input: %w", err)
	}
	if len(jobs) == 0 {
		return nil
	}
	if concurrency > len(jobs) {
		concurrency = len(jobs)
	}

	ctx, cancel := context.WithCancel(parent)
	defer cancel()

	var mu sync.Mutex
	var firstErr error
	setErr := func(err error) {
		mu.Lock()
		if firstErr == nil {
			firstErr = err
		}
		mu.Unlock()
	}

	work := make(chan checkJob, len(jobs))
	for _, job := range jobs {
		work <- job
	}
	close(work)

	var wg sync.WaitGroup
	for i := 0; i < concurrency; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for job := range work {
				if ctx.Err() != nil {
					return
				}
				if strings.TrimSpace(job.Server) == "" || job.Port < 1 || job.Port > 65535 || job.Secret == "" {
					if err := emitResult(w, &mu, checkResult{Index: job.Index, Error: invalidProxyReason}); err != nil {
						setErr(err)
						cancel()
					}
					continue
				}
				type checkOutcome struct {
					ping int64
					err  error
				}
				done := make(chan checkOutcome, 1)
				go func() {
					ping, err := check(ctx, job.Server, job.Port, job.Secret, timeoutSec)
					done <- checkOutcome{ping: ping, err: err}
				}()
				var ping int64
				var err error
				hardTimer := time.NewTimer(time.Duration(timeoutSec+8) * time.Second)
				select {
				case out := <-done:
					ping, err = out.ping, out.err
					hardTimer.Stop()
				case <-hardTimer.C:
					err = context.DeadlineExceeded
				case <-ctx.Done():
					err = ctx.Err()
					hardTimer.Stop()
				}
				res := checkResult{Index: job.Index}
				if err != nil {
					res.Error = sanitizeError(err, job.Secret)
				} else {
					res.OK = true
					res.Ping = ping
				}
				if writeErr := emitResult(w, &mu, res); writeErr != nil {
					setErr(writeErr)
					cancel()
					continue
				}
			}
		}()
	}

	wg.Wait()

	if firstErr != nil {
		return firstErr
	}
	if parent.Err() != nil {
		return parent.Err()
	}
	return nil
}

func clampFlag(value, minValue, maxValue int) int {
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}

func main() {
	concurrency := flag.Int("concurrency", defaultConcurrency, "max parallel checks")
	timeout := flag.Int("timeout", defaultTimeoutSec, "per-proxy timeout in seconds")
	dnsFlag := flag.String("dns", "", "comma-separated DNS servers for proxy hostnames")
	flag.Parse()

	for _, part := range strings.Split(*dnsFlag, ",") {
		if part = strings.TrimSpace(part); part != "" {
			checkDNS = append(checkDNS, part)
		}
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	coldStartRetryBudget.Store(1)

	if err := runChecks(
		ctx,
		os.Stdin,
		os.Stdout,
		clampFlag(*concurrency, minConcurrency, maxConcurrency),
		clampFlag(*timeout, minTimeoutSec, maxTimeoutSec),
		checkProxy,
	); err != nil {
		fmt.Fprintln(os.Stderr, sanitizeError(err, ""))
		os.Exit(1)
	}
}
