package lanternbridge

import (
	"fmt"

	"github.com/getlantern/radiance/backend"
	"github.com/getlantern/radiance/vpn"
)

// CancelConnect interrupts a connection attempt without waiting for the
// backend's tunnel lock. It is safe to call from Android's service main thread.
func CancelConnect() {
	state.mu.RLock()
	cancel := state.connectCancel
	state.mu.RUnlock()
	if cancel != nil {
		cancel()
	}
}

// Disconnect stops the Radiance tunnel but keeps its backend initialized so a
// later reconnect does not repeat global process initialization.
func Disconnect() error {
	b := currentBackend()
	if b == nil {
		return nil
	}
	CancelConnect()
	if b.VPNStatus() == vpn.Disconnected {
		return nil
	}
	_ = TrafficJSON() // capture the last active-connection counters before close
	state.trafficMu.Lock()
	for _, previous := range state.trafficSeen {
		state.completedUp += previous.up
		state.completedDn += previous.down
	}
	state.trafficSeen = make(map[string]byteTotals)
	if state.retentionPollCancel != nil {
		state.retentionPollCancel()
		state.retentionPollCancel = nil
	}
	state.trafficMu.Unlock()
	err := b.DisconnectVPN()
	setLastError(err)
	if err != nil {
		return fmt.Errorf("disconnect Radiance: %w", err)
	}
	return nil
}

// Status returns Radiance's current VPN status as a stable string.
func Status() string {
	b := currentBackend()
	if b == nil {
		return string(vpn.Disconnected)
	}
	return string(b.VPNStatus())
}

// LastError returns the last initialization/connect/disconnect error, if any.
func LastError() string {
	state.mu.RLock()
	defer state.mu.RUnlock()
	return state.lastErr
}

func currentBackend() *backend.LocalBackend {
	state.mu.RLock()
	defer state.mu.RUnlock()
	return state.backend
}

func setLastError(err error) {
	state.mu.Lock()
	defer state.mu.Unlock()
	if err == nil {
		state.lastErr = ""
	} else {
		state.lastErr = err.Error()
	}
}

// Shutdown releases the backend when the Android application process exits.
func Shutdown() {
	CancelConnect()
	state.mu.Lock()
	b := state.backend
	cancel := state.backendCancel
	state.backend = nil
	state.backendCancel = nil
	state.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	if b != nil {
		b.Close()
	}
}
