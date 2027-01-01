package proxy

import (
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

// spareStagger is how long an address is given alone before the next one
// starts beside it; one that fails sooner starts the next at once. A TLS
// handshake on a slow network takes a second or more, and every address
// started is another handshake on that network. A connection has about
// 10 seconds for the race (firefoxContext), so the last of the six
// addresses (sparesPerRace, own, two of the last resort) still has 2 or more.
var spareStagger = 1500 * time.Millisecond

// sparesPerRace is how many of the recommended location's found spares one
// connection tries: when they all fail, a new scan finds others.
const sparesPerRace = 3

// ownAvoid is how long a server's own address that did not answer goes
// after its spares that did, on the same network.
const ownAvoid = 5 * time.Minute

// ownFailed is when each server's own address last did not answer, by name.
var ownFailed sync.Map

// stallAvoid is how long an address whose handshake passes but whose
// sessions carry nothing goes last.
const stallAvoid = 10 * time.Minute

// A server address whose sessions keep dying soon after opening is avoided
// like a stalled one, so a path that drops connections is left for another
// address before the server failover reaches another server.
const (
	earlyLossLife    = 45 * time.Second
	earlyLossLimit   = 2
	earlyLossWindow  = 5 * time.Minute
	unstableEdgeLife = 10 * time.Minute
)

// stalledEdges holds, by "host|address", when a session there died before
// carrying anything (StallEdge).
var stalledEdges sync.Map

// unstableEdges holds, by "host|address", until when an address is avoided
// after its sessions kept dying early.
var unstableEdges sync.Map

// earlyLosses counts recent early deaths of sessions by "host|address".
var earlyLosses struct {
	mu sync.Mutex
	at map[string][]time.Time
}

// noteSessionEnded records that a session on proxyHost's edge (invalid:
// the server's own address) died after lived; when the same address loses
// sessions early repeatedly, the next redial tries another address first.
func noteSessionEnded(proxyHost string, edge netip.Addr, lived time.Duration) {
	if lived >= earlyLossLife || resolver.UpstreamProxy() != "" {
		return
	}
	host, _, err := net.SplitHostPort(proxyHost)
	if err != nil {
		return
	}
	host = strings.ToLower(host)
	if !strings.HasSuffix(host, spareHostSuffix) {
		return
	}
	key := host + "|" + edge.String()
	now := time.Now()
	earlyLosses.mu.Lock()
	recent := earlyLosses.at[key][:0]
	for _, at := range earlyLosses.at[key] {
		if now.Sub(at) < earlyLossWindow {
			recent = append(recent, at)
		}
	}
	recent = append(recent, now)
	if len(recent) < earlyLossLimit {
		if earlyLosses.at == nil {
			earlyLosses.at = make(map[string][]time.Time)
		}
		earlyLosses.at[key] = recent
		earlyLosses.mu.Unlock()
		return
	}
	delete(earlyLosses.at, key)
	earlyLosses.mu.Unlock()
	if !edge.IsValid() {
		ownFailed.Store(host, now)
		logx.Info("Guardian server dropped the connection early at its own address; trying spare addresses next proxy=%s", proxyHost)
		return
	}
	unstableEdges.Store(host+"|"+edge.String(), now.Add(unstableEdgeLife))
	if w, ok := workingSpares.Load(host); ok && w.(netip.Addr) == edge {
		workingSpares.Delete(host)
	}
	logx.Info("Guardian server dropped the connection early on an address; trying another address next proxy=%s edge=%s", proxyHost, edge)
}

// edgeUnstable reports whether a was avoided after its sessions kept dying
// early.
func edgeUnstable(host string, a netip.Addr) bool {
	key := strings.ToLower(host) + "|" + a.String()
	v, ok := unstableEdges.Load(key)
	if !ok {
		return false
	}
	if time.Now().After(v.(time.Time)) {
		unstableEdges.Delete(key)
		return false
	}
	return true
}

// sessionEdge is the address a new session of proxyHost's is on: the spare
// that answered last, or an invalid one for the server's own address.
func sessionEdge(proxyHost string) netip.Addr {
	host, _, err := net.SplitHostPort(proxyHost)
	if err != nil {
		return netip.Addr{}
	}
	a, _ := workingSpare(host)
	return a
}

// stallEdge records that a session of proxyHost's on edge (invalid: the
// server's own address) died before carrying anything: an operator that
// lets the handshake through and then stalls the connection. The next
// redials try the other addresses first: the spares after the own address,
// the next spare after a spare.
func stallEdge(proxyHost string, edge netip.Addr) {
	host, _, err := net.SplitHostPort(proxyHost)
	if err != nil || !strings.HasSuffix(strings.ToLower(host), spareHostSuffix) || resolver.UpstreamProxy() != "" {
		return
	}
	key := strings.ToLower(host)
	if !edge.IsValid() {
		ownFailed.Store(key, time.Now())
		logx.Info("Guardian server takes the handshake at its own address but carries nothing; trying its spare addresses next proxy=%s", proxyHost)
		return
	}
	stalledEdges.Store(key+"|"+edge.String(), time.Now())
	if w, ok := workingSpare(host); ok && w == edge {
		workingSpares.Delete(key)
	}
	logx.Info("a spare address of Guardian server takes the handshake but carries nothing; trying the next one proxy=%s edge=%s", proxyHost, edge)
}

// edgeStalled reports whether a session on host's address a died before
// carrying anything within stallAvoid.
func edgeStalled(host string, a netip.Addr) bool {
	v, ok := stalledEdges.Load(strings.ToLower(host) + "|" + a.String())
	return ok && time.Since(v.(time.Time)) < stallAvoid
}

// ForgetEdgeFailures forgets which own and spare addresses answered: on
// another network, the own ones may answer again.
func ForgetEdgeFailures() {
	ownFailed.Clear()
	workingSpares.Clear()
	stalledEdges.Clear()
	unstableEdges.Clear()
	earlyLosses.mu.Lock()
	earlyLosses.at = nil
	earlyLosses.mu.Unlock()
}

func ownFailedRecently(host string) bool {
	v, ok := ownFailed.Load(strings.ToLower(host))
	return ok && time.Since(v.(time.Time)) < ownAvoid
}
