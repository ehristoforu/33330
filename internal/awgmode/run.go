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
	phaseCache := NewPhaseCache()
	if cfg.PhaseCachePath != "" {
		if err := phaseCache.LoadFile(cfg.PhaseCachePath); err != nil && logf != nil {
			logf("LOG|WARP phase cache: %v", err)
		}
	}
	if cfg.NetworkKey != "" {
		if cached := phaseCache.Get(cfg.NetworkKey); cached >= Phase1STUNBurst && cfg.Endpoint != "" {
			seed := seed64()
			decision := SelectWarpPhase(0, cached, seed)
			if err := SendPhase1DecoyBurstWithTTL(cfg.Endpoint, decision.DecoyCount, decision.DecoyTTL, seed); err == nil && logf != nil {
				logf("LOG|WARP phase1 burst: %d пакетов · TTL %d", decision.DecoyCount, decision.DecoyTTL)
			}
		}
	}
	if cfg.PhaseCachePath != "" {
		defer func() {
			if err := phaseCache.SaveFile(cfg.PhaseCachePath); err != nil && logf != nil {
				logf("LOG|WARP phase cache save: %v", err)
			}
		}()
	}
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
	go statsLoop(done, dev.IpcGet, logf, 2*time.Second)
	go endpointLoop(done, dev, cfg, bind, logf, phaseCache)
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

func endpointLoop(done <-chan struct{}, dev *device.Device, cfg Config, bind *reservedBind, logf func(string, ...any), cache *PhaseCache) {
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
	const phase0Wait = 1200 * time.Millisecond
	const phaseStep = 1200 * time.Millisecond
	const staleAfter = 135 * time.Second
	const softRekeyAfter = 120 * time.Second
	const cycleCooldown = 15 * time.Second
	idx := 0
	phase := 0
	connected := false
	attempts := 0
	lastPhaseAt := time.Now()
	lastRebindAt := time.Now()
	logLine := func(format string, args ...any) {
		if logf != nil {
			logf(format, args...)
		}
	}
	logPhase := func(p int, ep string) {
		if cache != nil && cfg.NetworkKey != "" {
			if p == 2 {
				cache.Record(cfg.NetworkKey, Phase2HTTP2TCPSlot)
			} else if p == 1 {
				cache.Record(cfg.NetworkKey, Phase1STUNBurst)
			}
		}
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
	startCandidate := func(nextIdx, nextPhase int) {
		idx = nextIdx % len(eps)
		phase = nextPhase
		lastPhaseAt = time.Now()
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
		now := time.Now()
		if hsUnix > 0 && !connected {
			connected = true
			attempts = 0
			lastPhaseAt = now
			lastRebindAt = now
			if cache != nil && cfg.NetworkKey != "" {
				cache.Record(cfg.NetworkKey, Phase0Standard)
			}
			logLine("HANDSHAKE|ok")
			continue
		}
		if connected {
			if now.Unix()-hsUnix <= int64(staleAfter/time.Second) {
				if now.Sub(lastRebindAt) >= softRekeyAfter {
					rebind()
					lastRebindAt = now
					logLine("LOG|WARP soft rekey")
				}
				continue
			}
			connected = false
			logLine("LOG|WARP: сессия устарела, переподключение")
			rebind()
			startCandidate(idx+1, 1)
			primeBatch(idx)
			bind.Prime(eps[idx])
			setEndpoint(eps[idx])
			logPhase(phase, eps[idx])
			attempts = 1
			continue
		}
		if phase == 0 {
			if now.Sub(lastPhaseAt) < phase0Wait {
				continue
			}
			rebind()
			primeBatch(1)
			startCandidate(1, 1)
			bind.Prime(eps[idx])
			setEndpoint(eps[idx])
			logPhase(phase, eps[idx])
			attempts = 1
			continue
		}
		if attempts >= len(eps) {
			if now.Sub(lastPhaseAt) < cycleCooldown {
				continue
			}
			rebind()
			primeBatch(0)
			startCandidate(0, 1)
			bind.Prime(eps[idx])
			setEndpoint(eps[idx])
			logPhase(phase, eps[idx])
			attempts = 1
			continue
		}
		if now.Sub(lastPhaseAt) < phaseStep {
			continue
		}
		next := (idx + 1) % len(eps)
		if next%batchSize == 0 {
			phase = 2
			rebind()
			primeBatch(next)
		}
		startCandidate(next, phase)
		bind.Prime(eps[idx])
		setEndpoint(eps[idx])
		logPhase(phase, eps[idx])
		attempts++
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
