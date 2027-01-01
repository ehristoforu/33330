package link

import (
	"bytes"
	"compress/flate"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"

	"github.com/framecraft/framecraft/internal/config"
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
