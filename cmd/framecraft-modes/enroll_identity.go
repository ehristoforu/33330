package main

import (
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
	"time"
)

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
