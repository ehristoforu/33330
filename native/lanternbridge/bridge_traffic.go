package lanternbridge

import (
	"context"
	"encoding/json"
	"time"
)

// startRetentionPolling folds the active-connection counters into the
// retained totals every 150 ms.
//
// The retention design (TrafficJSON below) only folds a closed connection's
// bytes if SOME poll observed it while it was still active. The app polls
// /traffic at 1 Hz, and the CI probe made the gap precise: two real HTTP
// fetches through the SOCKS inbound closed between the app's one-second
// ticks and their bytes were folded into NOTHING — the exact shape of the
// field report (Lantern carries traffic while Down/Up/Speed sit at 0; only
// long-lived connections like Telegram ever surface). A busy tunnel can also
// make the 1.5 s /traffic request itself time out, skipping the tick
// entirely.
//
// This internal poller closes the gap without touching Radiance: 150 ms is
// well under the lifetime of any connection that carries payload, and
// TrafficJSON is safe to call concurrently (trafficMu + the tracker's own
// atomics). It is stopped in Disconnect and restarted per Connect, exactly
// like the counters themselves.
func startRetentionPolling() {
	state.trafficMu.Lock()
	if state.retentionPollCancel != nil {
		state.retentionPollCancel()
	}
	ctx, cancel := context.WithCancel(context.Background())
	state.retentionPollCancel = cancel
	state.trafficMu.Unlock()
	go func() {
		ticker := time.NewTicker(150 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				_ = TrafficJSON()
			}
		}
	}()
}

// TrafficJSON returns cumulative byte totals as {"tx":...,"rx":...}.
// Radiance exposes active connection byte counters; this wrapper retains the
// last observed totals when a connection closes between polling intervals.
func TrafficJSON() string {
	b := currentBackend()
	if b == nil {
		return "{\"tx\":0,\"rx\":0}"
	}
	connections, err := b.VPNConnections()
	if err != nil {
		return currentTrafficJSON()
	}

	current := make(map[string]byteTotals, len(connections))
	var liveUp, liveDown int64
	for _, connection := range connections {
		v := byteTotals{up: connection.Uplink, down: connection.Downlink}
		current[connection.ID] = v
		liveUp += v.up
		liveDown += v.down
	}

	state.trafficMu.Lock()
	for id, previous := range state.trafficSeen {
		if _, stillActive := current[id]; !stillActive {
			state.completedUp += previous.up
			state.completedDn += previous.down
		}
	}
	state.trafficSeen = current
	up := state.completedUp + liveUp
	down := state.completedDn + liveDown
	state.trafficMu.Unlock()

	encoded, err := json.Marshal(map[string]int64{"tx": up, "rx": down})
	if err != nil {
		return "{\"tx\":0,\"rx\":0}"
	}
	return string(encoded)
}

func currentTrafficJSON() string {
	state.trafficMu.Lock()
	defer state.trafficMu.Unlock()
	up, down := state.completedUp, state.completedDn
	for _, active := range state.trafficSeen {
		up += active.up
		down += active.down
	}
	encoded, _ := json.Marshal(map[string]int64{"tx": up, "rx": down})
	return string(encoded)
}

func resetTraffic() {
	state.trafficMu.Lock()
	state.trafficSeen = make(map[string]byteTotals)
	state.completedUp = 0
	state.completedDn = 0
	state.trafficMu.Unlock()
}
