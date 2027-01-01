package main

import (
	"crypto/x509"
	_ "embed"
	"encoding/json"
	"fmt"
	"net/http"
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
