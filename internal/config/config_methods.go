package config

import (
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

func (p *Profile) Defaults() {
	if p.Protocol == "" {
		p.Protocol = ProtocolQWDTT
	}
	if p.Method == "" {
		p.Method = MethodRaw
	}
	if p.Mode == "" {
		p.Mode = ModeRaw
	}
	if p.Carrier == "" {
		p.Carrier = CarrierTurn
	}
	if p.Provider == "" {
		p.Provider = ProviderVK
	}
	if p.AuthMode == "" {
		switch p.Provider {
		case ProviderVKAnon:
			p.AuthMode = "hashes"
		case ProviderOK:
			p.AuthMode = "guest"
		case ProviderJitsi:
			p.AuthMode = "room"
		case ProviderVKTeams:
			p.AuthMode = "guest"
		default:
			p.AuthMode = "account"
		}
	}
	if p.Obfs == "" {
		p.Obfs = "rtp-chacha"
	}
	if p.Workers <= 0 {
		p.Workers = 9
	}
	if p.MTU <= 0 {
		p.MTU = 1280
	}
	if p.Server.Port == 0 {
		p.Server.Port = 56000
	}
	if p.Server.RawPort == 0 {
		p.Server.RawPort = 56003
	}
	if len(p.DNS) == 0 {
		p.DNS = []string{"1.1.1.1", "1.0.0.1"}
	}
}

func (c *ServerConfig) Defaults() {
	if c.Version == 0 {
		c.Version = 1
	}
	if c.Listen == "" {
		c.Listen = "0.0.0.0:56000"
	}
	if c.RawListen == "" {
		c.RawListen = "0.0.0.0:56003"
	}
	if len(c.DNS) == 0 {
		c.DNS = []string{"1.1.1.1", "1.0.0.1"}
	}
	if c.Subnet == "" {
		c.Subnet = "10.77.0.0/16"
	}
	if c.TunName == "" {
		c.TunName = "framecraft0"
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	if c.AccessFile == "" {
		c.AccessFile = "access.json"
	}
}

func (c *ServerConfig) Validate() error {
	if _, _, err := net.SplitHostPort(c.Listen); err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	if c.RawListen != "" {
		if _, _, err := net.SplitHostPort(c.RawListen); err != nil {
			return fmt.Errorf("rawListen: %w", err)
		}
	}
	_, ipnet, err := net.ParseCIDR(c.Subnet)
	if err != nil {
		return fmt.Errorf("subnet: %w", err)
	}
	if ones, bits := ipnet.Mask.Size(); bits != 32 || ones > 30 {
		return errors.New("subnet must be IPv4 /16 or smaller")
	}
	for i := range c.Access {
		if c.Access[i].Password == "" {
			return fmt.Errorf("access[%d]: empty password", i)
		}
	}
	return nil
}

func (c *ServerConfig) AccessPath(dir string) string {
	if filepath.IsAbs(c.AccessFile) {
		return c.AccessFile
	}
	return filepath.Join(dir, c.AccessFile)
}

func LoadServer(path string) (*ServerConfig, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var c ServerConfig
	if err := json.Unmarshal(b, &c); err != nil {
		return nil, err
	}
	c.Defaults()
	if err := c.Validate(); err != nil {
		return nil, err
	}
	return &c, nil
}

func Save(path string, v any) error {
	b, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, append(b, '\n'), 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func ParsePort(s string, def int) int {
	s = strings.TrimSpace(s)
	if s == "" {
		return def
	}
	if n, err := strconv.Atoi(s); err == nil && n > 0 && n < 65536 {
		return n
	}
	if _, p, err := net.SplitHostPort(s); err == nil {
		if n, err := strconv.Atoi(p); err == nil {
			return n
		}
	}
	return def
}
