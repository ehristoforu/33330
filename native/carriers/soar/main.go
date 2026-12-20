package main

import (
	"bufio"
	"context"
	"crypto/ed25519"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/netip"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/getlantern/soar"
)

type settings struct {
	Transport            string `json:"transport"`
	Discovery            bool   `json:"discovery"`
	Country              string `json:"country"`
	DiscoveryWant        int    `json:"discoveryWant"`
	DiscoveryConcurrency int    `json:"discoveryConcurrency"`
	DiscoveryPaceMs      int    `json:"discoveryPaceMs"`
	SafeQName            int    `json:"safeQName"`
	MaxQName             int    `json:"maxQName"`
	MaxAnswer            int    `json:"maxAnswer"`
	HoldMs               int    `json:"holdMs"`
	MaxInflight          int    `json:"maxInflight"`
	MaxPathWindow        int    `json:"maxPathWindow"`
	MaxStreams           int    `json:"maxStreams"`
	StreamWindowKiB      int    `json:"streamWindowKiB"`
	SendBufferKiB        int    `json:"sendBufferKiB"`
	SessionIdleSeconds   int    `json:"sessionIdleSeconds"`
	DialTimeoutSeconds   int    `json:"dialTimeoutSeconds"`
}

type profile struct {
	Domain          string   `json:"domain"`
	ServerKey       string   `json:"server_public_key"`
	Resolvers       []string `json:"resolvers"`
	SystemResolvers []string `json:"system_resolvers"`
	Soar            settings `json:"soar"`
	SOCKS           string   `json:"socks"`
	SOCKSUser       string   `json:"socks_user"`
	SOCKSPass       string   `json:"socks_pass"`
}

type dialFunc func(context.Context, string, string) (net.Conn, error)

func defaultSettings() settings {
	return settings{
		Transport:            "auto",
		Discovery:            true,
		Country:              "IR",
		DiscoveryWant:        2,
		DiscoveryConcurrency: 2,
		DiscoveryPaceMs:      1000,
		SafeQName:            101,
		MaxQName:             253,
		MaxAnswer:            1232,
		HoldMs:               500,
		MaxInflight:          128,
		MaxPathWindow:        32,
		MaxStreams:           128,
		StreamWindowKiB:      256,
		SendBufferKiB:        64,
		SessionIdleSeconds:   90,
		DialTimeoutSeconds:   90,
	}
}

func clamp(value, low, high int) int {
	if value < low {
		return low
	}
	if value > high {
		return high
	}
	return value
}

func (s *settings) normalize() {
	switch s.Transport {
	case "auto", "on", "only", "off":
	default:
		s.Transport = "auto"
	}
	s.Country = strings.ToUpper(strings.TrimSpace(s.Country))
	if len(s.Country) != 2 || s.Country[0] < 'A' || s.Country[0] > 'Z' || s.Country[1] < 'A' || s.Country[1] > 'Z' {
		s.Country = ""
	}
	s.DiscoveryWant = clamp(s.DiscoveryWant, 1, 32)
	s.DiscoveryConcurrency = clamp(s.DiscoveryConcurrency, 1, 16)
	s.DiscoveryPaceMs = clamp(s.DiscoveryPaceMs, 100, 5000)
	s.MaxQName = clamp(s.MaxQName, 101, 253)
	s.SafeQName = clamp(s.SafeQName, 101, s.MaxQName)
	s.MaxAnswer = clamp(s.MaxAnswer, 512, 1232)
	s.HoldMs = clamp(s.HoldMs, 100, 1500)
	s.MaxInflight = clamp(s.MaxInflight, 8, 1024)
	s.MaxPathWindow = clamp(s.MaxPathWindow, 2, 128)
	s.MaxStreams = clamp(s.MaxStreams, 8, 256)
	s.StreamWindowKiB = clamp(s.StreamWindowKiB, 64, 1024)
	s.SendBufferKiB = clamp(s.SendBufferKiB, 32, 1024)
	s.SessionIdleSeconds = clamp(s.SessionIdleSeconds, 15, 110)
	s.DialTimeoutSeconds = clamp(s.DialTimeoutSeconds, 5, 120)
}

func normalizeZone(raw string) (string, error) {
	zone := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(raw), "."))
	if len(zone) < 3 || len(zone) > 45 || !strings.Contains(zone, ".") {
		return "", errors.New("use one lowercase ASCII tunnel domain, maximum 45 characters")
	}
	for _, label := range strings.Split(zone, ".") {
		if label == "" || len(label) > 63 || strings.HasPrefix(label, "-") || strings.HasSuffix(label, "-") {
			return "", errors.New("invalid tunnel domain")
		}
		for _, ch := range label {
			if !(ch >= 'a' && ch <= 'z' || ch >= '0' && ch <= '9' || ch == '-') {
				return "", errors.New("tunnel domain must use ASCII letters, numbers, dots and hyphens")
			}
		}
	}
	return zone, nil
}

func resolverAddresses(lists ...[]string) []string {
	seen := make(map[string]bool)
	var out []string
	for _, list := range lists {
		for _, raw := range list {
			r := strings.TrimPrefix(strings.TrimSpace(raw), "udp://")
			var address string
			if ip, err := netip.ParseAddr(r); err == nil {
				address = netip.AddrPortFrom(ip, 53).String()
			} else if ap, err := netip.ParseAddrPort(r); err == nil && ap.Port() != 0 {
				address = ap.String()
			} else {
				continue
			}
			if !seen[address] {
				seen[address] = true
				out = append(out, address)
			}
		}
	}
	return out
}

func resolverPlan(enabled bool, configured []string) ([]string, []string) {
	if !enabled || len(configured) <= 8 {
		return configured, nil
	}
	initial := append([]string(nil), configured[:8]...)
	candidates := append([]string(nil), configured[8:]...)
	return initial, candidates
}

func readProfile(path string) (profile, error) {
	p := profile{Soar: defaultSettings()}
	data, err := os.ReadFile(path)
	if err != nil || len(data) > 1<<20 {
		return p, errors.New("invalid configuration")
	}
	if err := json.Unmarshal(data, &p); err != nil {
		return p, errors.New("invalid configuration")
	}
	zone, err := normalizeZone(p.Domain)
	if err != nil {
		return p, err
	}
	p.Domain = zone
	p.Soar.normalize()
	key, err := base64.StdEncoding.DecodeString(strings.TrimSpace(p.ServerKey))
	if err != nil || len(key) != ed25519.PublicKeySize {
		return p, errors.New("server public key must be a base64 32-byte Ed25519 key")
	}
	p.ServerKey = base64.StdEncoding.EncodeToString(key)
	return p, nil
}

func (p profile) clientConfig(configured []string, logger *slog.Logger) soar.Config {
	key, _ := base64.StdEncoding.DecodeString(p.ServerKey)
	initial, candidates := resolverPlan(p.Soar.Discovery, configured)
	s := p.Soar
	return soar.Config{
		Zone:          p.Domain,
		ServerKey:     ed25519.PublicKey(key),
		Resolvers:     initial,
		TCP:           s.Transport,
		SafeQName:     s.SafeQName,
		MaxQName:      s.MaxQName,
		MaxAnswer:     s.MaxAnswer,
		Hold:          time.Duration(s.HoldMs) * time.Millisecond,
		MaxInflight:   s.MaxInflight,
		MaxPathWindow: s.MaxPathWindow,
		MaxStreams:    s.MaxStreams,
		StreamWindow:  uint64(s.StreamWindowKiB) * 1024,
		SendBuffer:    s.SendBufferKiB * 1024,
		SessionIdle:   time.Duration(s.SessionIdleSeconds) * time.Second,
		Discovery: soar.Discovery{
			Enabled:     s.Discovery,
			Country:     s.Country,
			Candidates:  candidates,
			Want:        s.DiscoveryWant,
			Concurrency: s.DiscoveryConcurrency,
			Pace:        time.Duration(s.DiscoveryPaceMs) * time.Millisecond,
		},
		Logger: logger,
	}
}

func startupHTTPS(ctx context.Context, dial dialFunc, roots *x509.CertPool) error {
	transport := &http.Transport{
		DialContext:         dial,
		DisableKeepAlives:   true,
		TLSClientConfig:     &tls.Config{MinVersion: tls.VersionTLS12, RootCAs: roots},
		TLSHandshakeTimeout: 45 * time.Second,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{
		Transport: transport,
		CheckRedirect: func(_ *http.Request, _ []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, "https://example.com/", nil)
	if err != nil {
		return err
	}
	resp, err := client.Do(req)
	if err != nil {
		var certificateError *tls.CertificateVerificationError
		if errors.As(err, &certificateError) {
			return errors.New("startup HTTPS certificate verification failed; check system certificates and device clock")
		}
		var networkError net.Error
		if ctx.Err() != nil || errors.As(err, &networkError) && networkError.Timeout() {
			return errors.New("startup HTTPS timed out; try another resolver, discovery or the Conservative preset")
		}
		return errors.New("startup HTTPS stream failed; try another resolver or the Conservative preset, and check server outbound HTTPS")
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 400 {
		return errors.New("startup HTTPS destination returned an unsuccessful status")
	}
	_, err = io.Copy(io.Discard, io.LimitReader(resp.Body, 1024))
	return err
}

func run() int {
	if len(os.Args) != 3 || os.Args[1] != "--framecraft-config" {
		fmt.Fprintln(os.Stderr, "Soar: expected private configuration file")
		return 2
	}
	p, err := readProfile(os.Args[2])
	if err != nil {
		fmt.Fprintf(os.Stderr, "Soar: %v\n", err)
		return 2
	}
	host, port, err := net.SplitHostPort(p.SOCKS)
	listenPort, _ := strconv.Atoi(port)
	if err != nil || host != "127.0.0.1" || listenPort < 1 || listenPort > 65535 {
		fmt.Fprintln(os.Stderr, "Soar: listener must be IPv4 loopback")
		return 2
	}
	if len(p.SOCKSUser) < 1 || len(p.SOCKSUser) > 255 || len(p.SOCKSPass) < 1 || len(p.SOCKSPass) > 255 {
		fmt.Fprintln(os.Stderr, "Soar: authenticated bridge required")
		return 2
	}
	resolvers := resolverAddresses(p.SystemResolvers, p.Resolvers)
	if len(resolvers) == 0 && !p.Soar.Discovery {
		fmt.Fprintln(os.Stderr, "Soar: add resolvers or enable Soar discovery")
		return 1
	}
	logger := slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: slog.LevelWarn}))
	client, err := soar.NewClient(p.clientConfig(resolvers, logger))
	if err != nil {
		fmt.Fprintf(os.Stderr, "Soar: %v\n", err)
		return 1
	}
	defer client.Close()
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		scanner := bufio.NewScanner(io.LimitReader(os.Stdin, 4096))
		for scanner.Scan() {
			if strings.TrimSpace(scanner.Text()) == "STOP" {
				break
			}
		}
		stop()
	}()
	dialTimeout := time.Duration(p.Soar.DialTimeoutSeconds) * time.Second
	probeCtx, cancel := context.WithTimeout(ctx, dialTimeout)
	err = startupHTTPS(probeCtx, client.DialContext, nil)
	cancel()
	if err != nil {
		if ctx.Err() != nil {
			return 0
		}
		if !client.Established() {
			fmt.Fprintln(os.Stderr, "Soar: no authenticated DNS tunnel; verify the public key and delegation, or enable discovery/change network resolvers")
		} else {
			fmt.Fprintf(os.Stderr, "Soar: %v\n", err)
		}
		return 1
	}
	listener, err := net.Listen("tcp", p.SOCKS)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Soar: %v\n", err)
		return 1
	}
	context.AfterFunc(ctx, func() { _ = listener.Close() })
	fmt.Println("SOAR_READY authenticated=1 https=1")
	serveSOCKS(ctx, listener, p.SOCKSUser, p.SOCKSPass, dialTimeout, func(ctx context.Context, target string) (net.Conn, error) {
		return client.DialContext(ctx, "tcp", target)
	})
	return 0
}

func main() { os.Exit(run()) }
