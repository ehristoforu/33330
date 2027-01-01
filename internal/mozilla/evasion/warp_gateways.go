package evasion

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"
)

// lastConn is the file the engine keeps its last gateways in: the one it
// used last (peer), and the ones before (recent), which it tries in turn,
// 5 s each, before it scans anew.
const lastConn = "aether-masque-lastconn.toml"

const (
	// keptGateways is how many gateways are kept per operator: WARP's
	// gateways are few, and those a network lets through fewer, so one
	// that worked is worth keeping for a while.
	keptGateways = 24
	// handedGateways is how many the engine gets without a check: those
	// that did not answer cost it 5 s each.
	handedGateways = 8
	// gatewayMisses is how many checks in a row a gateway may miss (while
	// others answered) before it is dropped.
	gatewayMisses = 3
)

// gatewayFile is where an operator's gateways are kept.
func gatewayFile(dir, key string) string {
	safe := strings.Map(func(r rune) rune {
		switch {
		case r >= 'a' && r <= 'z', r >= 'A' && r <= 'Z', r >= '0' && r <= '9', r == '-', r == '_':
			return r
		}
		return '_'
	}, key)
	if len(safe) > 80 {
		safe = safe[:80]
	}
	return filepath.Join(dir, "gateways", safe+".json")
}

// gatewayHistory is an operator's gateways (gatewayFile): the engine's
// carrier and noise profile they were reached with, and each gateway with
// when it last carried a tunnel and the checks it missed since.
type gatewayHistory struct {
	Carrier  string    `json:"carrier,omitempty"`
	Profile  string    `json:"profile,omitempty"`
	Gateways []gateway `json:"gateways"`
}

type gateway struct {
	Addr   string    `json:"addr"`
	Worked time.Time `json:"worked"`
	Missed int       `json:"missed,omitempty"`
}

func readHistory(dir, key string) gatewayHistory {
	var h gatewayHistory
	path := gatewayFile(dir, key)
	if raw, err := os.ReadFile(path); err == nil {
		_ = json.Unmarshal(raw, &h)
		return h
	}
	// Kept as the engine's own file until 1.0.22: its gateways, as of the
	// file's time.
	old := strings.TrimSuffix(path, ".json") + ".toml"
	info, err := os.Stat(old)
	if err != nil {
		return h
	}
	c := parseLastConn(old)
	h.Carrier, h.Profile = c.carrier, c.profile
	for _, addr := range append([]string{c.peer}, c.recent...) {
		h.add(addr, info.ModTime())
	}
	return h
}

// add keeps addr as having worked at at.
func (h *gatewayHistory) add(addr string, at time.Time) {
	if addr == "" {
		return
	}
	for i := range h.Gateways {
		if h.Gateways[i].Addr == addr {
			if at.After(h.Gateways[i].Worked) {
				h.Gateways[i].Worked = at
			}
			h.Gateways[i].Missed = 0
			return
		}
	}
	h.Gateways = append(h.Gateways, gateway{Addr: addr, Worked: at})
}

// tidy orders the gateways, the latest first, and drops those that missed
// gatewayMisses checks, did not work for networkForget, or are past
// keptGateways.
func (h *gatewayHistory) tidy(now time.Time) {
	kept := h.Gateways[:0]
	for _, g := range h.Gateways {
		if g.Missed < gatewayMisses && now.Sub(g.Worked) <= networkForget {
			kept = append(kept, g)
		}
	}
	slices.SortStableFunc(kept, func(a, b gateway) int { return b.Worked.Compare(a.Worked) })
	h.Gateways = kept[:min(len(kept), keptGateways)]
}

func (h gatewayHistory) addrs() []string {
	out := make([]string, 0, len(h.Gateways))
	for _, g := range h.Gateways {
		out = append(out, g.Addr)
	}
	return out
}

func writeHistory(dir, key string, h gatewayHistory) {
	raw, err := json.MarshalIndent(h, "", "  ")
	if err != nil {
		return
	}
	path := gatewayFile(dir, key)
	if writePrivate(path, raw) == nil {
		_ = os.Remove(strings.TrimSuffix(path, ".json") + ".toml")
	}
}
