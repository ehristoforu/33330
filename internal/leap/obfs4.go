package leap

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"

	"0xacab.org/leap/obfsvpn/client"
)

type Obfs4Config struct {
	Listen     string `json:"listen"`
	RemoteIP   string `json:"remoteIp"`
	RemotePort string `json:"remotePort"`
	Cert       string `json:"cert"`
}

func (c Obfs4Config) Validate() error {
	if _, _, err := net.SplitHostPort(strings.TrimSpace(c.Listen)); err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	if strings.TrimSpace(c.RemoteIP) == "" {
		return errors.New("remoteIp required")
	}
	port, err := strconv.Atoi(strings.TrimSpace(c.RemotePort))
	if err != nil || port < 1 || port > 65535 {
		return fmt.Errorf("remotePort: %q", c.RemotePort)
	}
	if strings.TrimSpace(c.Cert) == "" {
		return errors.New("cert required")
	}
	return nil
}

type obfsLogger struct {
	logf func(string, ...any)
}

func (l obfsLogger) Log(state, message string) {
	if l.logf != nil {
		l.logf("LOG|%s %s", state, message)
	}
}

func (l obfsLogger) Error(message string) {
	if l.logf != nil {
		l.logf("LOG|error: %s", message)
	}
}

func RunObfs4Proxy(ctx context.Context, cfg Obfs4Config, logf func(string, ...any)) error {
	if err := cfg.Validate(); err != nil {
		return err
	}
	cctx, cancel := context.WithCancel(ctx)
	defer cancel()
	c, err := client.NewClient(cctx, cancel, client.Config{
		ProxyAddr:  strings.TrimSpace(cfg.Listen),
		RemoteIP:   strings.TrimSpace(cfg.RemoteIP),
		RemotePort: strings.TrimSpace(cfg.RemotePort),
		Obfs4Cert:  strings.TrimSpace(cfg.Cert),
	})
	if err != nil {
		return err
	}
	c.EventLogger = obfsLogger{logf: logf}
	if logf != nil {
		logf("LOG|obfs4 proxy %s -> %s:%s", cfg.Listen, cfg.RemoteIP, cfg.RemotePort)
	}
	if _, err := c.Start(); err != nil {
		return err
	}
	return nil
}
