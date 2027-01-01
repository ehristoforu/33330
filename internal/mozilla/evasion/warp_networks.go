package evasion

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// warpRemember is how long a network's strikes are kept (a connection
// that did not get through to Guardian directly): after it, the network is
// tried directly again, in case it has changed.
const warpRemember = 24 * time.Hour

// networkForget drops a network, and a gateway, not seen working for this
// long.
const networkForget = 30 * 24 * time.Hour

// clock is time.Now; tests replace it.
var clock = time.Now

// networks guards networks.json, ways.json, and the gateway files.
var networks sync.Mutex

// strikes is what networks.json keeps of a network: the direct connections
// in a row that did not get through, the last at At.
type strikes struct {
	Count int       `json:"strikes"`
	At    time.Time `json:"at"`
}

// NetworkStrikes is how many connections in a row did not get through to
// Mozilla directly on the network, the last within warpRemember
// (networks.json in the engine's folder).
func (builtin) NetworkStrikes(dir, key string) int {
	if key == "" {
		return 0
	}
	networks.Lock()
	defer networks.Unlock()
	s, ok := readStrikes(dir)[key]
	if !ok || clock().Sub(s.At) >= warpRemember {
		return 0
	}
	return s.Count
}

// NetworkNote records how a direct connection went: through, the strikes
// are forgotten; not, one more. Networks not seen for networkForget are
// dropped.
func (builtin) NetworkNote(dir, key string, direct bool) {
	if key == "" {
		return
	}
	networks.Lock()
	defer networks.Unlock()
	nets := readStrikes(dir)
	now := clock()
	if direct {
		if _, ok := nets[key]; !ok {
			return
		}
		delete(nets, key)
	} else {
		s := nets[key]
		if now.Sub(s.At) >= warpRemember {
			s.Count = 0
		}
		s.Count, s.At = min(s.Count+1, 9), now
		nets[key] = s
	}
	for k, s := range nets {
		if now.Sub(s.At) > networkForget {
			delete(nets, k)
		}
	}
	raw, err := json.MarshalIndent(struct {
		Networks map[string]strikes `json:"networks"`
	}{nets}, "", "  ")
	if err == nil {
		_ = writePrivate(filepath.Join(dir, "networks.json"), raw)
	}
}

func readStrikes(dir string) map[string]strikes {
	var saved struct {
		Networks map[string]strikes `json:"networks"`
	}
	if raw, err := os.ReadFile(filepath.Join(dir, "networks.json")); err == nil {
		_ = json.Unmarshal(raw, &saved)
	}
	if saved.Networks == nil {
		saved.Networks = map[string]strikes{}
	}
	return saved.Networks
}
