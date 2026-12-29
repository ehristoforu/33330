package link

import (
	"bytes"
	"compress/flate"
	"crypto/aes"
	"crypto/cipher"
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

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
)

var ErrNotLink = errors.New("link: not recognized")

func b64(b []byte) string { return base64.RawURLEncoding.EncodeToString(b) }
func unb64(s string) ([]byte, error) {
	return base64.RawURLEncoding.DecodeString(strings.TrimSpace(s))
}

func Encode(p config.Profile, _ string) (string, error) {
	p.Defaults()
	peer := net.JoinHostPort(p.Server.Host, strconv.Itoa(p.Server.Port))
	name := p.Name
	switch p.Protocol {
	case config.ProtocolQWDTT:
		q := url.Values{}
		q.Set("name", name)
		q.Set("peer", peer)
		q.Set("hashes", p.Invite)
		q.Set("workers", strconv.Itoa(p.Workers))
		q.Set("port", "9000")
		if p.Server.RawPort > 0 {
			q.Set("raw", strconv.Itoa(p.Server.RawPort))
		}
		q.Set("direct", strconv.Itoa(p.Server.RawPort+1))
		q.Set("pass", p.Server.Password)
		if strings.EqualFold(p.Provider, config.ProviderVKTeams) {
			q.Set("provider", "teams")
		}
		return "qwdtt://config?" + q.Encode(), nil
	case config.ProtocolWDTTPlus:
		var meta struct {
			WgPort    int `json:"wg_port"`
			LocalPort int `json:"local_port"`
		}
		if p.CarrierConfig != "" {
			_ = json.Unmarshal([]byte(p.CarrierConfig), &meta)
		}
		if meta.WgPort <= 0 {
			meta.WgPort = 56001
		}
		if meta.LocalPort <= 0 {
			meta.LocalPort = 9000
		}
		q := url.Values{}
		q.Set("v", "1")
		q.Set("host", p.Server.Host)
		q.Set("dtls", strconv.Itoa(p.Server.Port))
		q.Set("wg", strconv.Itoa(meta.WgPort))
		q.Set("local", strconv.Itoa(meta.LocalPort))
		q.Set("password", p.Server.Password)
		q.Set("hashes", p.Invite)
		q.Set("name", first(name, "WDTT Plus "+p.Server.Host))
		return "wdtt://connect?" + q.Encode(), nil
	case config.ProtocolCSQTT:
		q := url.Values{}
		q.Set("v", "2")
		q.Set("host", p.Server.Host)
		q.Set("peer", strconv.Itoa(p.Server.Port))
		q.Set("password", p.Server.Password)
		if name != "" {
			q.Set("name", name)
		}
		if p.Invite != "" {
			q.Set("hashes", p.Invite)
		}
		if strings.EqualFold(p.Provider, config.ProviderVKTeams) {
			q.Set("prefer_teams", "1")
		}
		return "csqtt://connect?" + q.Encode(), nil
	case config.ProtocolMRTT:
		q := url.Values{}
		q.Set("v", "2")
		q.Set("host", p.Server.Host)
		q.Set("peer", strconv.Itoa(p.Server.Port))
		q.Set("password", p.Server.Password)
		if name != "" {
			q.Set("name", name)
		}
		blob, err := encryptQuery("mrtt-chiper-key", "connect?"+q.Encode())
		if err != nil {
			return "", err
		}
		return "mrtt://" + b64(blob), nil
	case config.ProtocolFreeTurn:
		obj := map[string]any{
			"name":     name,
			"peer":     peer,
			"provider": "vk",
			"vk":       p.Invite,
			"password": p.Server.Password,
		}
		if p.Carrier == config.CarrierDirect || strings.EqualFold(p.Provider, config.ProviderManual) {
			obj["provider"] = "direct"
		}
		raw, err := json.Marshal(obj)
		if err != nil {
			return "", err
		}
		return "freeturn://" + b64(raw), nil
	case config.ProtocolOpenFlux:
		obj := map[string]any{
			"name":       name,
			"secret":     p.Server.Password,
			"transports": []map[string]string{{"type": "direct", "dial": peer}},
		}
		raw, err := json.Marshal(obj)
		if err != nil {
			return "", err
		}
		var z bytes.Buffer
		w, _ := flate.NewWriter(&z, flate.BestCompression)
		_, _ = w.Write(raw)
		_ = w.Close()
		return "openflux://v1/" + b64(z.Bytes()), nil
	case config.ProtocolOpenFluxK:
		raw := strings.TrimSpace(p.CarrierConfig)
		if raw == "" || !json.Valid([]byte(raw)) {
			return "", errors.New("link: openfluxkey profile has no configuration")
		}
		return "openflux://import?data=" + base64.RawURLEncoding.EncodeToString([]byte(raw)), nil
	case config.ProtocolOLCRTC:
		host := p.Room.URL
		if host == "" {
			host = p.Invite
		}
		if host == "" {
			return "", errors.New("link: olcrtc profile has no room")
		}
		transport := "datachannel"
		if p.Obfs == "rtp-srtp" {
			transport = "vp8channel"
		}
		return "olcrtc://jitsi?" + transport + "@" + url.PathEscape(host) + "#" + p.Server.Password + "$" + url.QueryEscape(name), nil
	case config.ProtocolSSTP:
		u := url.URL{Scheme: "sstp", Host: peer, User: url.UserPassword(p.TurnUser, p.TurnPass)}
		if name != "" {
			u.Fragment = name
		}
		return u.String(), nil
	case config.ProtocolToTS:
		raw := strings.TrimSpace(p.CarrierConfig)
		if raw == "" || !json.Valid([]byte(raw)) {
			return "", errors.New("link: tots profile has no configuration")
		}
		return "tots://" + base64.RawURLEncoding.EncodeToString([]byte(raw)), nil
	case config.ProtocolJorey:
		raw := strings.TrimSpace(p.CarrierConfig)
		if raw == "" || !json.Valid([]byte(raw)) {
			return "", errors.New("link: jorey profile has no configuration")
		}
		return "jorey://" + base64.RawURLEncoding.EncodeToString([]byte(raw)), nil
	default:
		return "", fmt.Errorf("link: protocol %s has no foreign link format", p.Protocol)
	}
}

func encryptQuery(seed, plain string) ([]byte, error) {
	key := sha256.Sum256([]byte(seed))
	block, err := aes.NewCipher(key[:])
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}
	return gcm.Seal(nonce, nonce, []byte(plain), nil), nil
}

func Decode(raw string) (config.Profile, error) {
	raw = strings.TrimSpace(raw)
	low := strings.ToLower(raw)
	switch {
	case strings.HasPrefix(low, "qwdtt:"):
		return fromQWDTT(raw)
	case strings.HasPrefix(low, "wdtt://"):
		return fromWDTT(raw)
	case strings.HasPrefix(low, "freeturn://"):
		return fromFreeturn(raw)
	case strings.HasPrefix(low, "mrtt://"):
		return fromEncryptedQuery(raw, "mrtt://", "mrtt-chiper-key", obfs.SaltMRTT)
	case strings.HasPrefix(low, "csqtt://"):
		if strings.HasPrefix(low, "csqtt://connect?") {
			return fromCSQTTQuery(raw)
		}
		return fromEncryptedQuery(raw, "csqtt://", "csqtt-chiper-key", obfs.SaltCSQTT)
	case strings.HasPrefix(low, "olcrtc://"):
		return fromOlcrtc(raw)
	case strings.HasPrefix(low, "openflux://import"):
		return fromOpenFluxKey(raw)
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

func DecodePass(raw, _ string) (config.Profile, error) {
	return Decode(raw)
}

func fromCSQTTQuery(raw string) (config.Profile, error) {
	u, err := url.Parse(raw)
	if err != nil {
		return config.Profile{}, err
	}
	q := u.Query()
	if q.Get("v") != "" && q.Get("v") != "2" {
		return config.Profile{}, errors.New("csqtt: unsupported link version")
	}
	host := strings.TrimSpace(q.Get("host"))
	port := atoi(q.Get("peer"), 46000)
	if host == "" {
		return config.Profile{}, errors.New("csqtt: missing host")
	}
	p := config.Profile{
		Name:     first(q.Get("name"), q.Get("remark"), "CSQTT "+host),
		Carrier:  config.CarrierTurn,
		Provider: config.ProviderVK,
		AuthMode: "account",
		Invite:   q.Get("hashes"),
		Protocol: config.ProtocolCSQTT,
		Method:   config.MethodRaw,
		Mode:     config.ModeRaw,
		Server:   config.Server{Host: host, Port: port, Password: q.Get("password")},
	}
	if strings.EqualFold(q.Get("prefer_teams"), "1") || strings.EqualFold(q.Get("prefer_teams"), "true") {
		p.Provider = config.ProviderVKTeams
		p.AuthMode = "guest"
	}
	p.Defaults()
	return p, nil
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
	p.Provider = config.ProviderVK
	p.AuthMode = "account"
	p.Invite = first(q.Get("hashes"), q.Get("vkHashes"))
	if strings.EqualFold(q.Get("provider"), "teams") {
		p.Provider = config.ProviderVKTeams
		p.AuthMode = "guest"
	}
	p.Protocol = config.ProtocolQWDTT
	p.Method = config.MethodRaw
	p.Mode = config.ModeRaw
	p.Workers = atoi(q.Get("workers"), 9)
	p.Defaults()
	return p, nil
}

func fromWDTT(raw string) (config.Profile, error) {
	var p config.Profile
	if strings.HasPrefix(strings.ToLower(raw), "wdtt://connect?") {
		u, err := url.Parse(raw)
		if err != nil {
			return p, err
		}
		q := u.Query()
		host := strings.TrimSpace(q.Get("host"))
		if host == "" {
			return p, errors.New("wdtt: missing host")
		}
		dtls := atoi(first(q.Get("dtls"), q.Get("peer")), 56000)
		name := first(q.Get("name"), "WDTT Plus "+host)
		cfg, _ := json.Marshal(map[string]any{
			"type": "wdttplus", "name": name, "server": host, "server_port": dtls,
			"password": q.Get("password"), "hashes": q.Get("hashes"),
			"wg_port": atoi(q.Get("wg"), 56001), "local_port": atoi(q.Get("local"), 9000),
		})
		p.Name = name
		p.Server = config.Server{Host: host, Port: dtls, Password: q.Get("password")}
		p.Carrier = config.CarrierTurn
		p.Provider = config.ProviderVKAnon
		p.AuthMode = "hashes"
		p.Invite = q.Get("hashes")
		p.Protocol = config.ProtocolWDTTPlus
		p.Method = config.MethodRaw
		p.Mode = config.ModeRaw
		p.CarrierConfig = string(cfg)
		p.Defaults()
		return p, nil
	}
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
	p.Protocol = config.ProtocolQWDTT
	p.Method = config.MethodRaw
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromOpenFluxKey(raw string) (config.Profile, error) {
	var p config.Profile
	u, err := url.Parse(raw)
	if err != nil {
		return p, err
	}
	data := u.Query().Get("data")
	if data == "" {
		return p, errors.New("openfluxkey: missing data")
	}
	if blob, err := base64.RawURLEncoding.DecodeString(strings.TrimRight(data, "=")); err == nil {
		data = string(blob)
	}
	var obj map[string]any
	if err := json.Unmarshal([]byte(data), &obj); err != nil {
		return p, err
	}
	host := str(obj["doc_url"])
	if host == "" {
		if urls, ok := obj["doc_urls"].([]any); ok && len(urls) > 0 {
			host = str(urls[0])
		}
	}
	if parsed, err := url.Parse(host); err == nil && parsed.Hostname() != "" {
		host = parsed.Hostname()
	}
	p.Name = first(str(obj["name"]), str(obj["tag"]), "OpenFlux Key")
	p.Server = config.Server{Host: host, Port: 443}
	p.Protocol = config.ProtocolOpenFluxK
	p.Method = config.MethodRaw
	p.CarrierConfig = data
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
	switch prefix {
	case "mrtt://":
		p.Protocol = config.ProtocolMRTT
	case "csqtt://":
		p.Protocol = config.ProtocolCSQTT
	default:
		p.Protocol = config.ProtocolQWDTT
	}
	p.Method = config.MethodRaw
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func fromOlcrtc(raw string) (config.Profile, error) {
	var p config.Profile
	body := raw[len("olcrtc://"):]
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
	p.Protocol = config.ProtocolOLCRTC
	p.Method = config.MethodTurn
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
	p.Protocol = config.ProtocolOpenFlux
	p.Method = config.MethodRaw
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
