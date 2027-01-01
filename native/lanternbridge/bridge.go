package lanternbridge

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"

	"github.com/getlantern/radiance/backend"
	"github.com/getlantern/radiance/vpn"
)

type byteTotals struct {
	up   int64
	down int64
}

func persistentDeviceID(dataDir string) (string, error) {
	path := filepath.Join(dataDir, ".lanternsecrets", ".deviceid")
	if existing, err := os.ReadFile(path); err == nil && len(existing) > 0 {
		return string(existing), nil
	}
	if err := os.MkdirAll(filepath.Dir(path), 0700); err != nil {
		return "", fmt.Errorf("create Lantern device identity directory: %w", err)
	}
	var raw [16]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return "", fmt.Errorf("generate Lantern device ID: %w", err)
	}
	raw[6] = (raw[6] & 0x0f) | 0x40
	raw[8] = (raw[8] & 0x3f) | 0x80
	id := fmt.Sprintf("%s-%s-%s-%s-%s", hex.EncodeToString(raw[0:4]), hex.EncodeToString(raw[4:6]), hex.EncodeToString(raw[6:8]), hex.EncodeToString(raw[8:10]), hex.EncodeToString(raw[10:16]))
	if err := os.WriteFile(path, []byte(id), 0600); err != nil {
		return "", fmt.Errorf("persist Lantern device ID: %w", err)
	}
	return id, nil
}

var state struct {
	mu            sync.RWMutex
	backend       *backend.LocalBackend
	backendCancel context.CancelFunc
	connectCancel context.CancelFunc
	connectID     uint64
	lastErr       string
	initialized   bool
	initErr       error
	trafficMu     sync.Mutex
	trafficSeen   map[string]byteTotals
	completedUp   int64
	completedDn   int64

	// retentionPollCancel stops the internal retention poller (see
	// startRetentionPolling). Guarded by trafficMu together with the maps.
	retentionPollCancel context.CancelFunc
}

// Init initializes Radiance once for this app process. The novpn build tag
// replaces Radiance's TUN inbound with a loopback-only mixed HTTP/SOCKS
// listener; MSN-GUARD remains the sole owner of Android's VpnService and TUN.
//
// The locale MUST be the device's real locale, not a hardcoded one: Radiance
// picks its direct-path DNS server from it (fa-IR → AliDNS, ru → Yandex,
// anything else → Quad9). The reference app passes the device locale the same
// way, and a hardcoded "en" made every direct-outbound lookup ride DoH to
// Quad9, which Iranian DPI resets — the field logs showed exactly that EOF
// cascade killing Lantern sessions after minutes of connected time.
// Init starts the Radiance backend. socksAddress is retained for the CLI's
// flag compatibility but is inert since 3.4.0 (the TUN build has no SOCKS
// inbound; the engine's own loopback tunnel proxy on 127.0.0.1:14986 serves
// app-side probes instead).
func Init(dataDir, logDir, socksAddress, locale string) error {
	state.mu.Lock()

	if state.backend != nil || state.initialized {
		state.mu.Unlock()
		return state.initErr
	}
	if dataDir == "" || logDir == "" {
		state.mu.Unlock()
		return errors.New("Radiance data and log directories are required")
	}

	ctx, cancel := context.WithCancel(context.Background())
	device, err := persistentDeviceID(dataDir)
	if err != nil {
		state.initErr = err
		state.initialized = true
		state.mu.Unlock()
		return err
	}
	b, err := backend.NewLocalBackend(ctx, backend.Options{
		DataDir:                  dataDir,
		LogDir:                   logDir,
		Locale:                   locale,
		DeviceID:                 device,
		LogLevel:                 "info",
		TelemetryConsent:         false,
		PreserveTelemetryConsent: false,
		// The Android sidecar has no gomobile bindings, so it supplies a pure-Go
		// platform interface; without one sing-box builds a netlink network
		// monitor that Android bans for unprivileged apps.
		PlatformInterface: newPlatformInterface(),
		// 3.4.0: no RADIANCE_USE_SOCKS_PROXY / RADIANCE_SOCKS_ADDRESS overrides
		// anymore — those belonged to the novpn proxy build. The real TUN
		// inbound (boxoptions_default.go) is compiled in now and takes the fd
		// our OpenTun serves from the app's handoff.
	})
	if err != nil {
		cancel()
		state.lastErr = err.Error()
		state.initErr = fmt.Errorf("initialize Radiance: %w", err)
		state.initialized = true
		state.mu.Unlock()
		return state.initErr
	}

	state.backend = b
	state.backendCancel = cancel
	state.lastErr = ""
	state.initialized = true
	state.initErr = nil
	state.mu.Unlock()
	// Start asynchronously. The control socket is already live, so the Android
	// service can report precise config/account errors instead of timing out
	// while Radiance performs its first network prewarm.
	go b.Start()
	return nil
}

// Connect waits for Radiance's current public configuration and connects using
// its automatic server selector. No private server credentials are required.
// Ready reports whether Radiance finished initialization and can serve control requests.
func Ready() bool {
	state.mu.RLock()
	defer state.mu.RUnlock()
	return state.backend != nil && state.initErr == nil
}

func Connect(timeoutSeconds int64) error {
	b := currentBackend()
	if b == nil {
		return errors.New("Radiance is not initialized")
	}
	if b.VPNStatus() == vpn.Connected {
		return nil
	}
	if timeoutSeconds < 30 {
		timeoutSeconds = 30
	}
	if timeoutSeconds > 300 {
		timeoutSeconds = 300
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutSeconds)*time.Second)
	state.mu.Lock()
	state.connectID++
	connectID := state.connectID
	state.connectCancel = cancel
	state.mu.Unlock()
	defer func() {
		cancel()
		state.mu.Lock()
		if state.connectID == connectID {
			state.connectCancel = nil
		}
		state.mu.Unlock()
	}()

	resetTraffic()
	err := b.ConnectVPN(ctx, vpn.AutoSelectTag)
	setLastError(err)
	if err != nil {
		return fmt.Errorf("connect to public Lantern servers: %w", err)
	}
	startRetentionPolling()
	return nil
}
