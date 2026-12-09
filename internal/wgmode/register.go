package wgmode

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"
)

const warpRegURL = "https://api.cloudflareclient.com/v0a2158/reg"

type warpRegPeer struct {
	PublicKey string `json:"public_key"`
	Endpoint  struct {
		Host  string `json:"host"`
		V4    string `json:"v4"`
		Ports []int  `json:"ports"`
	} `json:"endpoint"`
}

type warpRegConfig struct {
	ClientID  string        `json:"client_id"`
	Peers     []warpRegPeer `json:"peers"`
	Interface struct {
		Addresses struct {
			V4 string `json:"v4"`
			V6 string `json:"v6"`
		} `json:"addresses"`
		DNS struct {
			V4 string `json:"v4"`
			V6 string `json:"v6"`
		} `json:"dns"`
	} `json:"interface"`
}

type warpRegResponse struct {
	Config warpRegConfig `json:"config"`
	Error  string        `json:"error"`
}

// RegisterWarp регистрирует устройство в Cloudflare WARP и возвращает ini
// с уникальным ключом. Это единственный способ не делить endpoint с чужими.
func RegisterWarp(ctx context.Context) (string, error) {
	priv, pub, err := GenerateKeyPair()
	if err != nil {
		return "", err
	}
	body, _ := json.Marshal(map[string]string{
		"key":           pub,
		"install_id":    "",
		"fcm_token":     "",
		"tos":           time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"model":         "PC",
		"serial_number": "",
		"locale":        "en_US",
	})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, warpRegURL, bytes.NewReader(body))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("CF-Client-Version", "a-6.10-2158")
	req.Header.Set("User-Agent", "okhttp/3.12.1")
	resp, err := (&http.Client{Timeout: 30 * time.Second}).Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	var reg warpRegResponse
	if err := json.NewDecoder(resp.Body).Decode(&reg); err != nil {
		return "", fmt.Errorf("warp: decode: %w", err)
	}
	if resp.StatusCode/100 != 2 || len(reg.Config.Peers) == 0 {
		return "", fmt.Errorf("warp: register status %d: %s", resp.StatusCode, strings.TrimSpace(reg.Error))
	}
	return WarpIni(priv, reg.Config), nil
}

// WarpIni собирает клиентский ini из ответа регистрации.
func WarpIni(priv string, cfg warpRegConfig) string {
	peer := cfg.Peers[0]
	endpoint := peer.Endpoint.Host
	if endpoint == "" {
		endpoint = peer.Endpoint.V4
	}
	if endpoint == "" && len(peer.Endpoint.Ports) > 0 {
		endpoint = fmt.Sprintf("engage.cloudflareclient.com:%d", peer.Endpoint.Ports[0])
	}
	addr := cfg.Interface.Addresses.V4
	if addr != "" {
		addr += "/32"
	}
	if v6 := cfg.Interface.Addresses.V6; v6 != "" {
		if addr != "" {
			addr += ", "
		}
		addr += v6 + "/128"
	}
	dns := cfg.Interface.DNS.V4
	if dns == "" {
		dns = "1.1.1.1"
	}
	lines := []string{
		"[Interface]",
		"PrivateKey = " + priv,
		"Address = " + addr,
		"DNS = " + dns,
		"MTU = 1280",
		"",
		"[Peer]",
		"PublicKey = " + peer.PublicKey,
		"AllowedIPs = 0.0.0.0/0, ::/0",
		"Endpoint = " + endpoint,
		"PersistentKeepalive = 25",
	}
	return strings.Join(lines, "\n")
}
