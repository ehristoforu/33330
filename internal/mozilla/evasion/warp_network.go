package evasion

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
)

// NetworkStart puts the operator's gateways in front of the engine, the
// latest handedGateways of them (a check, NetworkChecked, may put others
// first), so switching operators does not start a new search each time;
// it returns the way that reached them there. Without any, the engine
// starts from the last ones it used anywhere.
func (builtin) NetworkStart(dir, key string) string {
	if key == "" {
		return ""
	}
	networks.Lock()
	defer networks.Unlock()
	way := readWays(dir)[key]
	if way == "plain" {
		// The engine's own name is no longer a way worth starting from:
		// a network that worked with it starts from the first way, another
		// name, which costs nothing and is what filters let through now
		// (Tunnels). Started from "plain", a cut there would move on to the
		// slow fragmenting ways before that one.
		way = ""
	}
	h := readHistory(dir, key)
	h.tidy(clock())
	if addrs := h.addrs(); len(addrs) > 0 {
		writeLastConn(dir, h, addrs[:min(len(addrs), handedGateways)])
	}
	return way
}

// NetworkGateways are the operator's gateways, the latest first.
func (builtin) NetworkGateways(dir, key string) []string {
	if key == "" {
		return nil
	}
	networks.Lock()
	defer networks.Unlock()
	h := readHistory(dir, key)
	h.tidy(clock())
	return h.addrs()
}

// NetworkChecked hands the engine the gateways that answered a check, the
// best first, and counts a miss against those that did not. With none
// answered, nothing changes: the check itself may be what did not get
// through (a way that cuts its handshakes into pieces gets through where
// a whole one does not).
func (builtin) NetworkChecked(dir, key string, answered, silent []string) {
	if key == "" || len(answered) == 0 {
		return
	}
	networks.Lock()
	defer networks.Unlock()
	h := readHistory(dir, key)
	for i := range h.Gateways {
		switch {
		case slices.Contains(answered, h.Gateways[i].Addr):
			h.Gateways[i].Missed = 0
		case slices.Contains(silent, h.Gateways[i].Addr):
			h.Gateways[i].Missed++
		}
	}
	h.tidy(clock())
	writeHistory(dir, key, h)
	writeLastConn(dir, h, answered[:min(len(answered), handedGateways)])
}

// NetworkReady keeps the gateway the engine works with now, and the way
// that reached it, for the operator.
func (builtin) NetworkReady(dir, key, way string) {
	if key == "" {
		return
	}
	networks.Lock()
	defer networks.Unlock()
	if c := parseLastConn(filepath.Join(dir, lastConn)); c.peer != "" {
		h := readHistory(dir, key)
		if c.carrier != "" {
			h.Carrier, h.Profile = c.carrier, c.profile
		}
		h.add(c.peer, clock())
		h.tidy(clock())
		writeHistory(dir, key, h)
	}
	if way == "" {
		return
	}
	ways := readWays(dir)
	if ways[key] == way {
		return
	}
	ways[key] = way
	if raw, err := json.MarshalIndent(ways, "", "  "); err == nil {
		_ = writePrivate(filepath.Join(dir, "ways.json"), raw)
	}
}

func readWays(dir string) map[string]string {
	ways := map[string]string{}
	if raw, err := os.ReadFile(filepath.Join(dir, "ways.json")); err == nil {
		_ = json.Unmarshal(raw, &ways)
	}
	return ways
}
