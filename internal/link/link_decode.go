package link

import (
	"encoding/json"
	"errors"
	"net/url"
	"strings"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
)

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
