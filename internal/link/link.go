// Package link encodes and decodes unitt:// profiles, and imports the link
// formats used by the projects Unitt grew out of.
package link

import (
	"bytes"
	"compress/flate"
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"strconv"
	"strings"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
)

var ErrNotLink = errors.New("link: not recognized")

const (
	prefixV1     = "unitt://v1/"
	prefixConfig = "unitt://config?"
	prefixShort  = "unitt://connect?"
)

func b64(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }
func unb64(s string) ([]byte, error) {
	return base64.RawURLEncoding.DecodeString(strings.TrimSpace(s))
}

// Encode produces the canonical compact link. If passphrase is non-empty the
// payload is encrypted.
func Encode(p config.Profile, passphrase string) (string, error) {
	p.Defaults()
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	if passphrase != "" {
		salt := make([]byte, 16)
		_, _ = rand.Read(salt)
		key := pbkdf2Key([]byte(passphrase), salt, 210000, 32)
		block, _ := aes.NewCipher(key)
		gcm, _ := cipher.NewGCM(block)
		nonce := make([]byte, gcm.NonceSize())
		_, _ = rand.Read(nonce)
		enc := gcm.Seal(nil, nonce, b, nil)
		blob := append(salt, nonce...)
		blob = append(blob, enc...)
		return prefixV1 + b64(blob) + "?enc=1", nil
	}
	var z bytes.Buffer
	w, _ := flate.NewWriter(&z, flate.BestCompression)
	_, _ = w.Write(b)
	_ = w.Close()
	return prefixV1 + b64(z.Bytes()), nil
}

// Decode parses any supported link into a Unitt profile.
func Decode(raw string) (config.Profile, error) {
	raw = strings.TrimSpace(raw)
	low := strings.ToLower(raw)
	switch {
	case strings.HasPrefix(low, "unitt://"):
		return parseUnitt(raw)
	case strings.HasPrefix(low, "qwdtt:"):
		return fromQWDTT(raw)
	case strings.HasPrefix(low, "wdtt://"):
		return fromWDTT(raw)
	case strings.HasPrefix(low, "freeturn://"):
		return fromFreeturn(raw)
	case strings.HasPrefix(low, "mrtt://"):
		return fromEncryptedQuery(raw, "mrtt://", "mrtt-chiper-key", obfs.SaltMRTT)
	case strings.HasPrefix(low, "csqtt://"):
		return fromEncryptedQuery(raw, "csqtt://", "csqtt-chiper-key", obfs.SaltCSQTT)
	case strings.HasPrefix(low, "olcrtc://"):
		return fromOlcrtc(raw)
	case strings.HasPrefix(low, "openflux://"):
		return fromOpenFlux(raw)
	case strings.Contains(low, "vk.com/call/join/"), strings.Contains(low, "vk.ru/call/join/"):
		return fromVKLink(raw)
	case strings.Contains(low, "ok.ru/joincall/"):
		return fromOKLink(raw)
	case strings.Contains(low, "telemost.yandex"):
		return fromTelemost(raw)
	}
	return config.Profile{}, ErrNotLink
}

func parseUnitt(raw string) (config.Profile, error) {
	var p config.Profile
	low := strings.ToLower(raw)
	if strings.HasPrefix(low, prefixConfig) || strings.HasPrefix(low, prefixShort) {
		u, err := url.Parse(raw)
		if err != nil {
			return p, err
		}
		q := u.Query()
		p.Name = q.Get("name")
		p.Server.Host = q.Get("host")
		p.Server.Port = atoi(q.Get("port"), 56000)
		p.Server.Password = first(q.Get("pass"), q.Get("password"))
		p.Carrier = first(q.Get("carrier"), config.CarrierTurn)
		p.Provider = first(q.Get("provider"), first(q.Get("vk"), ""))
		if p.Provider == "" {
			p.Provider = config.ProviderVK
		}
		// qWDTT называет VK Teams просто "teams".
		if strings.EqualFold(p.Provider, "teams") {
			p.Provider = config.ProviderVKTeams
		}
		p.Invite = first(q.Get("invite"), q.Get("hash"))
		if p.Invite == "" && q.Get("vk") != "" {
			p.Invite = q.Get("vk")
		}
		p.Mode = first(q.Get("mode"), config.ModeRaw)
		p.Obfs = q.Get("obfs")
		p.WrapSalt = q.Get("wrapSalt")
		p.Workers = atoi(q.Get("workers"), 9)
		p.Defaults()
		return p, nil
	}
	if !strings.HasPrefix(low, prefixV1) {
		return p, ErrNotLink
	}
	body := raw[len(prefixV1):]
	enc := false
	if i := strings.IndexAny(body, "?#"); i >= 0 {
		q := body[i+1:]
		body = body[:i]
		enc = strings.Contains(q, "enc=1")
	}
	blob, err := unb64(body)
	if err != nil {
		return p, err
	}
	if enc {
		if len(blob) < 28 {
			return p, errors.New("link: encrypted payload too short")
		}
		return p, errors.New("link: passphrase required")
	}
	// Deflate, then plain JSON as a fallback.
	if r := flate.NewReader(bytes.NewReader(blob)); r != nil {
		if plain, err := io.ReadAll(io.LimitReader(r, 1<<20)); err == nil && json.Valid(plain) {
			return p, json.Unmarshal(plain, &p)
		}
	}
	return p, json.Unmarshal(blob, &p)
}

// DecodePass decrypts an encrypted unitt link.
func DecodePass(raw, passphrase string) (config.Profile, error) {
	var p config.Profile
	if !strings.HasPrefix(strings.ToLower(raw), prefixV1) {
		return p, ErrNotLink
	}
	body := raw[len(prefixV1):]
	if i := strings.IndexAny(body, "?#"); i >= 0 {
		body = body[:i]
	}
	blob, err := unb64(body)
	if err != nil {
		return p, err
	}
	if len(blob) < 28 {
		return p, errors.New("link: short")
	}
	salt, nonce, ct := blob[:16], blob[16:28], blob[28:]
	key := pbkdf2Key([]byte(passphrase), salt, 210000, 32)
	block, _ := aes.NewCipher(key)
	gcm, _ := cipher.NewGCM(block)
	plain, err := gcm.Open(nil, nonce, ct, nil)
	if err != nil {
		return p, errors.New("link: wrong passphrase")
	}
	return p, json.Unmarshal(plain, &p)
}

func fromQWDTT(raw string) (config.Profile, error) {
	var p config.Profile
	s := raw
	if strings.HasPrefix(strings.ToLower(s), "qwdtt:config") {
		s = "qwdtt://config" + s[len("qwdtt:config"):]
	}
	u, err := url.Parse(s)
	if err != nil {
		return p, err
	}
	q := u.Query()
	p.Name = q.Get("name")
	peer := q.Get("peer")
	host, port := splitPeer(peer, 56000)
	p.Server = config.Server{Host: host, Port: port, RawPort: atoi(q.Get("raw"), 56003), Password: first(q.Get("pass"), q.Get("password"))}
	p.Carrier = config.CarrierTurn
	// VK отключил анонимные звонки 02.12.2026: qWDTT-ссылки открываются
	// аккаунтом, а хеш из ссылки остаётся приглашением в звонок.
	p.Provider = config.ProviderVK
	p.AuthMode = "account"
	p.Invite = first(q.Get("hashes"), q.Get("vkHashes"))
	// qWDTT умеет VK Teams гостем. Ключ из ссылки не выкидываем: способ
	// получения кредов пользователь может сменить, ключ остаётся.
	if strings.EqualFold(q.Get("provider"), "teams") {
		p.Provider = config.ProviderVKTeams
		p.AuthMode = "guest"
	}
	p.Mode = config.ModeRaw
	p.Workers = atoi(q.Get("workers"), 9)
	p.Defaults()
	return p, nil
}

func fromWDTT(raw string) (config.Profile, error) {
	var p config.Profile
	body := raw[len("wdtt://"):]
	f := strings.Split(body, ":")
	if len(f) < 6 {
		return p, errors.New("wdtt: expected 6 fields")
	}
	p.Server.Host = f[0]
	p.Server.Port = atoi(f[1], 56000)
	p.Server.Password = f[4]
	p.Invite = strings.Join(f[5:], ":")
	p.Name = "WDTT " + f[0]
	p.Carrier = config.CarrierTurn
	p.Provider = config.ProviderVKAnon
	p.AuthMode = "hashes"
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromFreeturn(raw string) (config.Profile, error) {
	var p config.Profile
	blob, err := unb64(raw[len("freeturn://"):])
	if err != nil {
		return p, err
	}
	var m map[string]any
	if err := json.Unmarshal(blob, &m); err != nil {
		return p, err
	}
	p.Name = str(m["name"])
	host, port := splitPeer(str(m["peer"]), 56000)
	p.Server = config.Server{Host: host, Port: port}
	p.Carrier = config.CarrierDirect
	if str(m["provider"]) == "vk" {
		p.Carrier = config.CarrierTurn
		p.Provider = config.ProviderVKAnon
		p.AuthMode = "hashes"
	}
	p.Invite = first(str(m["vk"]), str(m["key"]))
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromEncryptedQuery(raw, prefix, seed, salt string) (config.Profile, error) {
	var p config.Profile
	blob, err := unb64(raw[len(prefix):])
	if err != nil {
		return p, err
	}
	key := sha256.Sum256([]byte(seed))
	block, err := aes.NewCipher(key[:])
	if err != nil {
		return p, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return p, err
	}
	// The Android implementations use a 12-byte deterministic HMAC nonce.
	nonce := make([]byte, gcm.NonceSize())
	if len(blob) < len(nonce) {
		return p, errors.New("link: short")
	}
	copy(nonce, blob[:len(nonce)])
	plain, err := gcm.Open(nil, nonce, blob[len(nonce):], nil)
	if err != nil {
		return p, errors.New("link: cannot decrypt legacy link")
	}
	q, err := url.ParseQuery(strings.ReplaceAll(string(plain), "+", "%2B"))
	if err != nil {
		return p, err
	}
	p.Name = q.Get("name")
	hostport := q.Get("host")
	port := atoi(q.Get("peer"), 46000)
	if h, pp, err := net.SplitHostPort(hostport); err == nil {
		hostport, port = h, atoi(pp, port)
	}
	p.Server = config.Server{Host: hostport, Port: port, Password: q.Get("password")}
	p.Carrier = config.CarrierTurn
	p.Provider = config.ProviderVKAnon
	p.AuthMode = "hashes"
	p.WrapSalt = salt
	p.Invite = strings.ReplaceAll(q.Get("hashes"), "+", ",")
	if q.Get("max") != "" {
		p.Provider = config.ProviderMAX
		p.AuthMode = "account"
		p.Invite = q.Get("max")
	}
	if q.Get("jitsi") != "" {
		p.Provider = config.ProviderJitsi
		p.AuthMode = "room"
		p.Invite = q.Get("jitsi")
	}
	if p.AuthMode == "" {
		p.AuthMode = "hashes"
	}
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromOlcrtc(raw string) (config.Profile, error) {
	var p config.Profile
	body := raw[len("olcrtc://"):]
	// Provider?Transport@Room#Key$Mimo
	provider, rest, _ := strings.Cut(body, "?")
	transport, rest, _ := strings.Cut(rest, "@")
	room, key, _ := strings.Cut(rest, "#")
	key, _, _ = strings.Cut(key, "$")
	p.Provider = config.ProviderJitsi
	if strings.Contains(strings.ToLower(provider), "telemost") {
		p.Carrier = config.CarrierTelemost
		p.Room.RoomID = room
		p.Room.URL = "https://telemost.yandex.ru/j/" + room
	}
	if strings.Contains(strings.ToLower(transport), "vp8") || strings.Contains(strings.ToLower(transport), "sei") {
		p.Obfs = "rtp-srtp"
	}
	p.Name = provider + " / " + transport
	p.Server.Password = key
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromOpenFlux(raw string) (config.Profile, error) {
	var p config.Profile
	blob, err := unb64(raw[len("openflux://v1/"):])
	if err != nil {
		return p, err
	}
	r := flate.NewReader(bytes.NewReader(blob))
	plain, err := io.ReadAll(io.LimitReader(r, 1<<20))
	if err != nil {
		return p, err
	}
	var m struct {
		Name       string `json:"name"`
		Secret     string `json:"secret"`
		Transports []struct {
			Type string `json:"type"`
			URL  string `json:"url"`
			Dial string `json:"dial"`
		} `json:"transports"`
	}
	if err := json.Unmarshal(plain, &m); err != nil {
		return p, err
	}
	p.Name = m.Name
	p.Server.Password = m.Secret
	p.Carrier = config.CarrierDirect
	for _, t := range m.Transports {
		switch t.Type {
		case "direct":
			p.Carrier = config.CarrierDirect
			p.Server.Host, p.Server.Port = splitPeer(t.Dial, 56000)
		case "boards":
			p.Carrier = config.CarrierBoards
			p.Room.URL = t.URL
		case "yandex", "vyandex":
			p.Carrier = config.CarrierYadocs
			p.Room.URL = t.URL
		case "mailru":
			p.Carrier = config.CarrierMailru
			p.Room.URL = t.URL
		case "cupsonline":
			p.Carrier = config.CarrierCups
			p.Room.URL = t.URL
		case "avito":
			p.Carrier = config.CarrierAvito
			p.Room.URL = t.URL
		case "telemost":
			p.Carrier = config.CarrierTelemost
			p.Room.URL = t.URL
		}
	}
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromVKLink(raw string) (config.Profile, error) {
	p := config.Profile{
		Name:     "VK",
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderVK,
		Invite:   raw,
		Mode:     config.ModeRaw,
	}
	p.Defaults()
	return p, nil
}

func fromOKLink(raw string) (config.Profile, error) {
	p := config.Profile{
		Name:     "OK",
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderOK,
		Invite:   raw,
		Mode:     config.ModeRaw,
	}
	p.Defaults()
	return p, nil
}

func fromTelemost(raw string) (config.Profile, error) {
	p := config.Profile{
		Name:     "Telemost",
		Carrier:  config.CarrierTelemost,
		Provider: config.ProviderVK,
		Room:     config.RoomConfig{URL: raw},
		Mode:     config.ModeRaw,
	}
	p.Defaults()
	return p, nil
}

func splitPeer(s string, def int) (string, int) {
	s = strings.TrimSpace(s)
	if s == "" {
		return "", def
	}
	if h, p, err := net.SplitHostPort(s); err == nil {
		return h, atoi(p, def)
	}
	return s, def
}

func atoi(s string, def int) int {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil || n <= 0 || n > 65535 {
		return def
	}
	return n
}

func first(v ...string) string {
	for _, s := range v {
		if s != "" {
			return s
		}
	}
	return ""
}

func str(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	if v == nil {
		return ""
	}
	return fmt.Sprint(v)
}

// pbkdf2Key is a local implementation to keep the Go version requirement low.
func pbkdf2Key(password, salt []byte, iter, keyLen int) []byte {
	prf := hmac.New(sha256.New, password)
	hashLen := prf.Size()
	blocks := (keyLen + hashLen - 1) / hashLen
	out := make([]byte, 0, blocks*hashLen)
	var buf [4]byte
	for block := 1; block <= blocks; block++ {
		prf.Reset()
		prf.Write(salt)
		buf[0] = byte(block >> 24)
		buf[1] = byte(block >> 16)
		buf[2] = byte(block >> 8)
		buf[3] = byte(block)
		prf.Write(buf[:])
		u := prf.Sum(nil)
		t := append([]byte(nil), u...)
		for i := 1; i < iter; i++ {
			prf.Reset()
			prf.Write(u)
			u = prf.Sum(nil)
			for j := range t {
				t[j] ^= u[j]
			}
		}
		out = append(out, t...)
	}
	return out[:keyLen]
}
