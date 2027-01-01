package main

import (
	"bufio"
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/getlantern/soar"
)

type dialFunc func(context.Context, string, string) (net.Conn, error)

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
