package awgmode

import (
	"context"
	"fmt"
	"os"
	"strconv"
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
	bind := newReservedBind(cfg)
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
	go statsLoop(done, dev.IpcGet, logf, 5*time.Second)
	go endpointLoop(done, dev, cfg, bind, logf)
	<-ctx.Done()
	close(done)
	closed := make(chan struct{})
	go func() {
		dev.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(300 * time.Millisecond):
	}
	return nil
}

func endpointLoop(done <-chan struct{}, dev *device.Device, cfg Config, bind *reservedBind, logf func(string, ...any)) {
	eps := cfg.endpointList()
	if len(eps) <= 1 {
		return
	}
	pub, err := keyToHex(cfg.PeerPublicKey)
	if err != nil {
		return
	}
	keepalive := cfg.Keepalive
	if keepalive <= 0 {
		keepalive = 25
	}
	idx := 0
	next := time.Now().Add(2500 * time.Millisecond)
	ticker := time.NewTicker(250 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case <-done:
			return
		case <-ticker.C:
		}
		raw, err := dev.IpcGet()
		if err != nil {
			continue
		}
		if handshakeSeen(raw) {
			return
		}
		if time.Now().Before(next) {
			continue
		}
		idx = (idx + 1) % len(eps)
		bind.Prime(eps[idx])
		update := "public_key=" + pub + "\nendpoint=" + eps[idx] +
			"\npersistent_keepalive_interval=" + strconv.Itoa(keepalive) + "\n"
		if err := dev.IpcSet(update); err != nil {
			if logf != nil {
				logf("LOG|endpoint %s: %v", eps[idx], err)
			}
		} else if logf != nil {
			logf("LOG|endpoint fallback %s", eps[idx])
		}
		next = time.Now().Add(2500 * time.Millisecond)
	}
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
