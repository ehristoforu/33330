package main

import (
	"bytes"
	"context"
	"crypto/tls"
	"crypto/x509"
	"fmt"
	"io"
	"net"
	"net/http"
	"time"
)

func sendAttempt(attempt enrollAttempt, host, method, path string, body []byte, token string) ([]byte, error) {
	if attempt.noSni {
		return sendNoSni(attempt.ip, host, method, path, body, token, attempt.split)
	}
	return sendBootstrap(attempt.ip, host, method, path, body, token)
}

func patchEnrollment(attempt enrollAttempt, host, path string, body []byte, token string) error {
	if attempt.noSni {
		sibling := cfZeroBootstrapIPs[0]
		if attempt.ip == sibling {
			sibling = cfZeroBootstrapIPs[1]
		}
		var lastErr error
		for _, ip := range []string{attempt.ip, sibling} {
			if _, err := sendNoSni(ip, host, http.MethodPatch, path, body, token, attempt.split); err == nil {
				return nil
			} else {
				lastErr = err
			}
		}
		return lastErr
	}
	_, err := sendBootstrap(attempt.ip, host, http.MethodPatch, path, body, token)
	if err == nil {
		return nil
	}
	sibling := bootstrapIPs[0]
	if attempt.ip == sibling {
		sibling = bootstrapIPs[1]
	}
	if _, retryErr := sendBootstrap(sibling, host, http.MethodPatch, path, body, token); retryErr == nil {
		return nil
	}
	return err
}

func newCFRequest(host, method, path string, body []byte, token string) (*http.Request, error) {
	req, err := http.NewRequest(method, "https://"+host+path, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Host = host
	req.Header.Set("User-Agent", cfUserAgent)
	req.Header.Set("CF-Client-Version", cfClientVer)
	req.Header.Set("Content-Type", "application/json; charset=UTF-8")
	req.Header.Set("Accept", "application/json")
	req.Header.Set("Accept-Encoding", "identity")
	req.Header.Set("Connection", "close")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	return req, nil
}

func sendNoSni(ip, host, method, path string, body []byte, token string, split bool) ([]byte, error) {
	req, err := newCFRequest(host, method, path, body, token)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5500*time.Millisecond)
	defer cancel()
	return doHTTP(noSniClient(ip, host, split), req.WithContext(ctx))
}

func sendBootstrap(ip, host, method, path string, body []byte, token string) ([]byte, error) {
	req, err := newCFRequest(host, method, path, body, token)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5500*time.Millisecond)
	defer cancel()
	return doHTTP(bootstrapClient(ip, host), req.WithContext(ctx))
}

type splitFirstWriteConn struct {
	net.Conn
	split bool
}

func (c *splitFirstWriteConn) Write(p []byte) (int, error) {
	if !c.split && len(p) >= 10 {
		c.split = true
		n1, err := c.Conn.Write(p[:2])
		if err != nil {
			return n1, err
		}
		n2, err := c.Conn.Write(p[2:])
		return n1 + n2, err
	}
	c.split = true
	return c.Conn.Write(p)
}

func noSniClient(ip, host string, split bool) *http.Client {
	dialer := &net.Dialer{Timeout: 4 * time.Second}
	verify := func(cs tls.ConnectionState) error {
		if len(cs.PeerCertificates) == 0 {
			return fmt.Errorf("empty certificate chain")
		}
		roots := rootPool()
		inter := x509.NewCertPool()
		for _, cert := range cs.PeerCertificates[1:] {
			inter.AddCert(cert)
		}
		_, err := cs.PeerCertificates[0].Verify(x509.VerifyOptions{
			DNSName:       host,
			Roots:         roots,
			Intermediates: inter,
		})
		return err
	}
	tr := &http.Transport{
		DisableKeepAlives: true,
		DialTLSContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
			conn, err := dialer.DialContext(ctx, "tcp", net.JoinHostPort(ip, "443"))
			if err != nil {
				return nil, err
			}
			var wrapped net.Conn = conn
			if split {
				wrapped = &splitFirstWriteConn{Conn: conn}
			}
			tc := tls.Client(wrapped, &tls.Config{
				MinVersion:         tls.VersionTLS12,
				InsecureSkipVerify: true,
				VerifyConnection:   verify,
			})
			if err := tc.HandshakeContext(ctx); err != nil {
				_ = conn.Close()
				return nil, err
			}
			return tc, nil
		},
	}
	return &http.Client{Transport: tr, Timeout: 6 * time.Second}
}

func bootstrapClient(ip, host string) *http.Client {
	dialer := &net.Dialer{Timeout: 4 * time.Second}
	tr := &http.Transport{
		DisableKeepAlives: true,
		TLSClientConfig:   &tls.Config{MinVersion: tls.VersionTLS12, ServerName: host, RootCAs: rootPool()},
		DialContext: func(ctx context.Context, network, _ string) (net.Conn, error) {
			return dialer.DialContext(ctx, network, net.JoinHostPort(ip, "443"))
		},
	}
	return &http.Client{Transport: tr, Timeout: 6 * time.Second}
}

func doHTTP(client *http.Client, req *http.Request) ([]byte, error) {
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 128*1024))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return raw, nil
}
