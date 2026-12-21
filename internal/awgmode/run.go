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
	if eps := cfg.endpointList(); len(eps) > 1 {
		if winner := raceEndpoints(ctx, cfg, eps); winner != "" {
			cfg.Endpoint = winner
			cfg.Endpoints = reorderEndpoints(eps, winner)
			if logf != nil {
				logf("LOG|WARP race выбрал %s", winner)
			}
		}
	}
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
	const batchSize = 4
	const phase0Wait = 800 * time.Millisecond
	const phaseStep = 1100 * time.Millisecond
	const staleAfter = 135 * time.Second
	idx := 0
	phase := 0
	connected := false
	lastPhaseAt := time.Now()
	logLine := func(format string, args ...any) {
		if logf != nil {
			logf(format, args...)
		}
	}
	logPhase := func(p int, ep string) {
		logLine("PHASE|%d|%s", p, ep)
	}
	primeBatch := func(start int) {
		batch := make([]string, 0, batchSize)
		for i := 0; i < batchSize && i < len(eps); i++ {
			batch = append(batch, eps[(start+i)%len(eps)])
		}
		bind.PrimeBatch(batch)
	}
	setEndpoint := func(ep string) {
		update := "public_key=" + pub + "\nendpoint=" + ep +
			"\npersistent_keepalive_interval=0\npersistent_keepalive_interval=" + strconv.Itoa(keepalive) + "\n"
		if err := dev.IpcSet(update); err != nil {
			logLine("LOG|endpoint %s: %v", ep, err)
		} else {
			logLine("LOG|endpoint %s", ep)
		}
	}
	rebind := func() {
		if err := dev.IpcSet("listen_port=0"); err != nil {
			logLine("LOG|WARP rebind: %v", err)
		}
	}
	primeBatch(0)
	logPhase(0, eps[0])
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
		hsUnix, _, _ := parsePeerStats(raw)
		if hsUnix > 0 && !connected {
			connected = true
			lastPhaseAt = time.Now()
			logLine("HANDSHAKE|ok")
			continue
		}
		if connected {
			if time.Now().Unix()-hsUnix <= int64(staleAfter/time.Second) {
				continue
			}
			connected = false
			phase = 1
			lastPhaseAt = time.Now().Add(-phaseStep)
			logLine("LOG|WARP: сессия устарела, переподключение")
		}
		now := time.Now()
		if phase == 0 {
			if now.Sub(lastPhaseAt) < phase0Wait {
				continue
			}
			phase = 1
			idx = 1 % len(eps)
			rebind()
			primeBatch(idx)
			bind.Prime(eps[idx])
			setEndpoint(eps[idx])
			logPhase(phase, eps[idx])
			lastPhaseAt = now
			continue
		}
		if now.Sub(lastPhaseAt) < phaseStep {
			continue
		}
		idx = (idx + 1) % len(eps)
		if idx%batchSize == 0 {
			if phase < 2 {
				phase = 2
			}
			rebind()
			primeBatch(idx)
		}
		bind.Prime(eps[idx])
		setEndpoint(eps[idx])
		logPhase(phase, eps[idx])
		lastPhaseAt = now
	}
}

func parsePeerStats(raw string) (hsUnix int64, tx, rx uint64) {
	for _, line := range splitLines(raw) {
		k, v, ok := cutOnce(line, "=")
		if !ok {
			continue
		}
		v = strings.TrimSpace(v)
		switch k {
		case "last_handshake_time_sec":
			hsUnix, _ = strconv.ParseInt(v, 10, 64)
		case "tx_bytes":
			tx, _ = strconv.ParseUint(v, 10, 64)
		case "rx_bytes":
			rx, _ = strconv.ParseUint(v, 10, 64)
		}
	}
	return hsUnix, tx, rx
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
