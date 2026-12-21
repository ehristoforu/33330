package awgmode

import (
	"context"
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/device"
)

func RunDevice(ctx context.Context, tunFile *os.File, cfg Config, logf func(string, ...any)) error {
	raw, err := cfg.ToUAPI()
	if err != nil {
		return err
	}
	mtu := cfg.MTU
	if mtu <= 0 {
		mtu = 1280
	}
	devTun := newFdTun(tunFile, mtu)
	bind := newReservedBind(cfg.ReservedBytes(), cfg.HasReserved())
	logger := device.NewLogger(device.LogLevelError, "")
	dev := device.NewDevice(devTun, bind, logger)
	if err := dev.IpcSet(raw); err != nil {
		dev.Close()
		return fmt.Errorf("awg: ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return fmt.Errorf("awg: up: %w", err)
	}
	if logf != nil {
		logf("OK|tunnel up endpoint=%s awg=%t", cfg.Endpoint, cfg.Awg.Jc > 0 || cfg.Awg.S1 > 0)
	}
	done := make(chan struct{})
	go statsLoop(done, dev.IpcGet, logf, 10*time.Second)
	<-ctx.Done()
	close(done)
	dev.Close()
	return nil
}

func splitLines(s string) []string {
	s = strings.ReplaceAll(s, "\r\n", "\n")
	return strings.Split(s, "\n")
}

func cutOnce(s, sep string) (string, string, bool) {
	i := strings.Index(s, sep)
	if i < 0 {
		return "", "", false
	}
	return s[:i], s[i+len(sep):], true
}
