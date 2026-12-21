package main

import (
	"bytes"
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	_ "embed"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"
)

//go:embed roots.pem
var embeddedRootPEM []byte

func rootPool() *x509.CertPool {
	pool, err := x509.SystemCertPool()
	if err != nil || pool == nil {
		pool = x509.NewCertPool()
	}
	pool.AppendCertsFromPEM(embeddedRootPEM)
	return pool
}

const (
	cfAPIHost     = "api.cloudflareclient.com"
	cfZeroHost    = "zero-trust-client.cloudflareclient.com"
	cfRegPath     = "/v0a2158/reg"
	cfClientVer   = "a-6.11-2223"
	cfUserAgent   = "okhttp/3.12.1"
	cfDefaultPeer = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
)

var bootstrapIPs = []string{"162.159.197.3", "162.159.197.4", "162.159.36.1", "162.159.46.1"}

var cfZeroBootstrapIPs = []string{"162.159.137.105", "162.159.138.105"}

type warpIdentity struct {
	OK            bool   `json:"ok"`
	PrivateKey    string `json:"privateKey"`
	PublicKey     string `json:"publicKey"`
	PeerPublicKey string `json:"peerPublicKey"`
	ClientID      string `json:"clientId"`
	Reserved      []int  `json:"reserved"`
	AddressV4     string `json:"addressV4"`
	AddressV6     string `json:"addressV6"`
	RegID         string `json:"regId"`
	Token         string `json:"token"`
	AccountType   string `json:"accountType"`
	Error         string `json:"error,omitempty"`
}

type regData struct {
	ID          string `json:"id"`
	Token       string `json:"token"`
	WarpEnabled bool   `json:"warp_enabled"`
	AccountType string `json:"account_type"`
	ClientID    string `json:"client_id"`
	Config      struct {
		ClientID string `json:"client_id"`
		Peers    []struct {
			PublicKey string `json:"public_key"`
		} `json:"peers"`
		Interface struct {
			Addresses struct {
				V4 string `json:"v4"`
				V6 string `json:"v6"`
			} `json:"addresses"`
		} `json:"interface"`
	} `json:"config"`
	Addresses struct {
		V4 string `json:"v4"`
		V6 string `json:"v6"`
	} `json:"addresses"`
}

type enrollAttempt struct {
	ip    string
	split bool
	noSni bool
}

func enrollAttempts() []enrollAttempt {
	return []enrollAttempt{
		{ip: cfZeroBootstrapIPs[0], split: false, noSni: true},
		{ip: cfZeroBootstrapIPs[1], split: false, noSni: true},
		{ip: cfZeroBootstrapIPs[0], split: true, noSni: true},
		{ip: cfZeroBootstrapIPs[1], split: true, noSni: true},
		{ip: bootstrapIPs[0], split: false, noSni: false},
		{ip: bootstrapIPs[1], split: false, noSni: false},
	}
}

func mainEnroll() error {
	var lastErr error
	for _, attempt := range enrollAttempts() {
		priv, pub, err := newKeypair()
		if err != nil {
			return err
		}
		body, err := registrationBody(pub)
		if err != nil {
			return err
		}
		host := cfAPIHost
		if attempt.noSni {
			host = cfZeroHost
		}
		raw, err := sendAttempt(attempt, host, http.MethodPost, cfRegPath, body, "")
		if err != nil {
			lastErr = err
			continue
		}
		reg, err := parseRegResponse(raw)
		if err != nil {
			lastErr = err
			continue
		}
		if !reg.WarpEnabled && reg.ID != "" && reg.Token != "" {
			patchPath := cfRegPath + "/" + reg.ID
			patchBody := []byte(`{"warp_enabled":true}`)
			if err := patchEnrollment(attempt, host, patchPath, patchBody, reg.Token); err != nil {
				lastErr = err
				continue
			}
		}
		id := buildIdentity(priv, pub, reg)
		out, err := json.Marshal(id)
		if err != nil {
			return err
		}
		fmt.Println(string(out))
		return nil
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("enroll failed")
	}
	return lastErr
}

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

func newKeypair() (string, string, error) {
	key, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return "", "", err
	}
	return base64.StdEncoding.EncodeToString(key.Bytes()),
		base64.StdEncoding.EncodeToString(key.PublicKey().Bytes()), nil
}

func registrationBody(pub string) ([]byte, error) {
	tos := time.Now().UTC().Format("2006-01-02T15:04:05.000Z")
	payload := map[string]string{
		"key":        pub,
		"install_id": "",
		"fcm_token":  "",
		"tos":        tos,
		"model":      "Android",
		"type":       "Android",
		"locale":     "en_US",
	}
	return json.Marshal(payload)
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

func parseRegResponse(raw []byte) (regData, error) {
	var reg regData
	var probe struct {
		Success *bool           `json:"success"`
		Result  json.RawMessage `json:"result"`
	}
	if err := json.Unmarshal(raw, &probe); err != nil {
		return reg, fmt.Errorf("bad response: %w", err)
	}
	if probe.Success != nil && !*probe.Success {
		return reg, fmt.Errorf("registration rejected")
	}
	target := raw
	if len(probe.Result) > 0 && probe.Result[0] == '{' {
		target = probe.Result
	}
	if err := json.Unmarshal(target, &reg); err != nil {
		return reg, fmt.Errorf("parse registration: %w", err)
	}
	if reg.ID == "" || reg.Token == "" {
		return reg, fmt.Errorf("missing id/token")
	}
	if reg.ClientID == "" {
		reg.ClientID = reg.Config.ClientID
	}
	if reg.Config.Interface.Addresses.V4 == "" && reg.Addresses.V4 != "" {
		reg.Config.Interface.Addresses.V4 = reg.Addresses.V4
		reg.Config.Interface.Addresses.V6 = reg.Addresses.V6
	}
	if reg.Config.Interface.Addresses.V4 == "" {
		return reg, fmt.Errorf("missing v4 address")
	}
	return reg, nil
}

func buildIdentity(priv, pub string, reg regData) warpIdentity {
	peer := cfDefaultPeer
	if len(reg.Config.Peers) > 0 && reg.Config.Peers[0].PublicKey != "" {
		peer = reg.Config.Peers[0].PublicKey
	}
	reserved := parseReserved(reg.ClientID)
	v4 := stripCIDR(reg.Config.Interface.Addresses.V4)
	v6 := stripCIDR(reg.Config.Interface.Addresses.V6)
	account := reg.AccountType
	if account == "" {
		account = "free"
	}
	return warpIdentity{
		OK:            true,
		PrivateKey:    priv,
		PublicKey:     pub,
		PeerPublicKey: peer,
		ClientID:      reg.ClientID,
		Reserved:      []int{int(reserved[0]), int(reserved[1]), int(reserved[2])},
		AddressV4:     v4,
		AddressV6:     v6,
		RegID:         reg.ID,
		Token:         reg.Token,
		AccountType:   account,
	}
}

func stripCIDR(s string) string {
	s = strings.TrimSpace(s)
	if i := strings.IndexByte(s, '/'); i >= 0 {
		s = s[:i]
	}
	return s
}

func parseReserved(raw string) [3]byte {
	var out [3]byte
	s := strings.TrimSpace(raw)
	s = strings.Trim(s, "[]")
	s = strings.TrimSpace(s)
	if s == "" {
		return out
	}
	parts := strings.Split(s, ",")
	if len(parts) == 3 {
		ok := true
		for i, p := range parts {
			n, err := strconv.Atoi(strings.TrimSpace(p))
			if err != nil || n < 0 || n > 255 {
				ok = false
				break
			}
			out[i] = byte(n)
		}
		if ok {
			return out
		}
	}
	if len(s) == 6 {
		if dec, err := hex.DecodeString(s); err == nil && len(dec) == 3 {
			copy(out[:], dec)
			return out
		}
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding} {
		if dec, err := enc.DecodeString(s); err == nil && len(dec) == 3 {
			copy(out[:], dec)
			return out
		}
	}
	return out
}
