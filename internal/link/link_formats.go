package link

import (
	"bytes"
	"compress/flate"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/url"
	"strings"

	"github.com/framecraft/framecraft/internal/config"
)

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
