package wgmode

import (
	"fmt"
	"strconv"
	"strings"
)

type WGConfig struct {
	PrivateKey string
	Address    string
	DNS        string
	MTU        int
	PeerPublic string
	AllowedIPs string
	Endpoint   string
	Keepalive  int
}

func ParseWGConfig(ini string) (WGConfig, error) {
	var c WGConfig
	section := ""
	for _, line := range strings.Split(ini, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section = strings.ToLower(strings.Trim(line, "[]"))
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		k, v = strings.ToLower(strings.TrimSpace(k)), strings.TrimSpace(v)
		set := func(dst *string) { *dst = v }
		switch section + "/" + k {
		case "interface/privatekey":
			set(&c.PrivateKey)
		case "interface/address":
			set(&c.Address)
		case "interface/dns":
			set(&c.DNS)
		case "interface/mtu":
			if n, err := strconv.Atoi(v); err == nil {
				c.MTU = n
			}
		case "peer/publickey":
			set(&c.PeerPublic)
		case "peer/allowedips":
			set(&c.AllowedIPs)
		case "peer/endpoint":
			set(&c.Endpoint)
		case "peer/persistentkeepalive":
			low := v
			if i := strings.IndexByte(low, '-'); i > 0 {
				low = low[:i]
			}
			if n, err := strconv.Atoi(strings.TrimSpace(low)); err == nil {
				c.Keepalive = n
			}
		}
	}
	if c.PrivateKey == "" || c.Address == "" || c.PeerPublic == "" {
		return c, fmt.Errorf("wgmode: incomplete config")
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	return c, nil
}

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
