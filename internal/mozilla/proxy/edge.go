package proxy

import (
	"encoding/binary"
	"fmt"
	"math/rand/v2"
	"net"
	"net/netip"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"

	"github.com/framecraft/framecraft/internal/mozilla/evasion"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

// Edges: other addresses of Guardian servers, for a network that slows or
// drops the one a server's name resolves to. The address can decide where
// the traffic leaves, so which addresses a server may use is the build's
// profile's to say (evasion.ServerAddresses); the built-in profile knows
// none, and every server keeps its own. Both ways keep the server's name as
// the TLS name and the certificate check, and its port:
//   - the custom edge (network.edge), recommended location only: an IP, or
//     a range from which each connection picks one, used in place of the
//     server's own address;
//   - spare edges: when the server's own address does not answer, a few
//     spare addresses are tried beside it (withSpares): for the
//     recommended location the ones the device's own search found on its
//     network (ScanEdges, the fastest first), else the profile's, and last
//     the profile's last resort; for another server the profile's other
//     addresses of it. The one that answered is tried first the next time.

// spareHostSuffix is the domain of the servers the spare edges are for:
// they are Fastly's addresses, so they serve only names hosted there.
const spareHostSuffix = ".fastly-masque.net"

var (
	edge       atomic.Pointer[netip.Prefix]
	spareEdges atomic.Pointer[[]netip.Addr]
	// workingSpares is the spare address that answered last, by server name.
	workingSpares sync.Map
	recommendedMu sync.Mutex
	// recommendedHosts are the names of the recommended location's servers
	// (NewController notes them).
	recommendedHosts = map[string]bool{}
	// onSpareNeeded runs, in its own goroutine, when a recommended server's
	// own address did not answer; exhausted when its spares did not either.
	onSpareNeeded atomic.Pointer[func(exhausted bool)]
)

// OnSpareEdgesNeeded sets what runs when a recommended server's own address
// did not answer (exhausted: nor any spare): the service scans for spares
// of this network then, in the background.
func OnSpareEdgesNeeded(f func(exhausted bool)) {
	if f == nil {
		onSpareNeeded.Store(nil)
		return
	}
	onSpareNeeded.Store(&f)
}

func spareNeeded(exhausted bool) {
	if f := onSpareNeeded.Load(); f != nil {
		go (*f)(exhausted)
	}
}

// ParseEdge reads a network.edge value: empty (none), an IP, or a range.
func ParseEdge(spec string) (netip.Prefix, bool, error) {
	spec = strings.TrimSpace(spec)
	if spec == "" {
		return netip.Prefix{}, false, nil
	}
	if strings.Contains(spec, "/") {
		p, err := netip.ParsePrefix(spec)
		if err != nil {
			return netip.Prefix{}, false, fmt.Errorf("%q is not an IP or a range such as 192.0.2.0/24", spec)
		}
		return p.Masked(), true, nil
	}
	a, err := netip.ParseAddr(spec)
	if err != nil {
		return netip.Prefix{}, false, fmt.Errorf("%q is not an IP or a range such as 192.0.2.0/24", spec)
	}
	return netip.PrefixFrom(a, a.BitLen()), true, nil
}

// SetEdge sets network.edge; empty turns it off.
func SetEdge(spec string) error {
	p, ok, err := ParseEdge(spec)
	if err != nil {
		return err
	}
	if !ok {
		edge.Store(nil)
		return nil
	}
	edge.Store(&p)
	logx.Info("connections to Guardian's recommended location go to the custom edge=%s", p)
	return nil
}

// SetSpareEdges sets the recommended location's spare addresses, the ones
// a search found; none (or none valid) keeps the profile's.
func SetSpareEdges(ips []string) {
	var addrs []netip.Addr
	for _, s := range ips {
		if a, err := netip.ParseAddr(strings.TrimSpace(s)); err == nil {
			addrs = append(addrs, a)
		}
	}
	// A new set starts without the one that answered last.
	for _, host := range recommendedList() {
		workingSpares.Delete(host)
	}
	if len(addrs) == 0 {
		spareEdges.Store(nil)
		return
	}
	spareEdges.Store(&addrs)
}

func spares() []netip.Addr {
	if p := spareEdges.Load(); p != nil {
		return *p
	}
	return evasion.ServerAddresses().Spares
}

// noteRecommended records that u is a server of the recommended location.
func noteRecommended(u *url.URL, recommended bool) {
	if u == nil || !recommended {
		return
	}
	recommendedMu.Lock()
	recommendedHosts[strings.ToLower(u.Hostname())] = true
	recommendedMu.Unlock()
}

func recommendedList() []string {
	recommendedMu.Lock()
	defer recommendedMu.Unlock()
	out := make([]string, 0, len(recommendedHosts))
	for h := range recommendedHosts {
		out = append(out, h)
	}
	return out
}

// workingSpare is the spare address of host that answered last.
func workingSpare(host string) (netip.Addr, bool) {
	v, ok := workingSpares.Load(strings.ToLower(host))
	if !ok {
		return netip.Addr{}, false
	}
	return v.(netip.Addr), true
}

func isRecommendedHost(host string) bool {
	recommendedMu.Lock()
	defer recommendedMu.Unlock()
	return recommendedHosts[strings.ToLower(host)]
}

// customEdge returns the custom edge's address for a server of host, a
// random one of a range; false without one, or for another location.
func customEdge(host string) (netip.Addr, bool) {
	p := edge.Load()
	if p == nil || !isRecommendedHost(host) {
		return netip.Addr{}, false
	}
	return pickIn(*p), true
}

// spareEdgesFor returns the spare addresses to try for host after its own,
// the one that answered last first: the recommended location's, or a
// city's other addresses. None for another server, for the recommended
// location with a custom edge, or through the user's upstream proxy.
func spareEdgesFor(host string) []netip.Addr {
	host = strings.ToLower(host)
	if !strings.HasSuffix(host, spareHostSuffix) || resolver.UpstreamProxy() != "" {
		return nil
	}
	var list []netip.Addr
	if isRecommendedHost(host) {
		if edge.Load() != nil {
			return nil
		}
		list = append(list, spares()...)
		if len(list) > sparesPerRace {
			list = list[:sparesPerRace]
		}
		for _, a := range evasion.ServerAddresses().LastResort {
			if !containsAddr(list, a) {
				list = append(list, a)
			}
		}
	} else {
		list = evasion.ServerAddresses().Others(host)
	}
	if len(list) == 0 {
		return nil
	}
	out := make([]netip.Addr, 0, len(list))
	w, ok := workingSpare(host)
	if ok {
		out = append(out, w)
	}
	var stalled []netip.Addr
	for _, a := range list {
		switch {
		case ok && a == w:
		case edgeStalled(host, a) || edgeUnstable(host, a):
			// Its handshake passes and nothing more, or it keeps dropping
			// sessions early: last.
			stalled = append(stalled, a)
		default:
			out = append(out, a)
		}
	}
	return append(out, stalled...)
}

// pickIn returns a random address of p, avoiding the first and last of an
// IPv4 range of more than two (its network and broadcast addresses).
func pickIn(p netip.Prefix) netip.Addr {
	base := p.Addr()
	hostBits := base.BitLen() - p.Bits()
	if hostBits == 0 {
		return base
	}
	if base.Is4() {
		size := uint32(1) << hostBits
		offset := rand.Uint32N(size)
		if size > 2 {
			offset = 1 + rand.Uint32N(size-2)
		}
		b := base.As4()
		binary.BigEndian.PutUint32(b[:], binary.BigEndian.Uint32(b[:])+offset)
		return netip.AddrFrom4(b)
	}
	// IPv6: random bits in the last 64 at most.
	if hostBits > 64 {
		hostBits = 64
	}
	b := base.As16()
	var low uint64
	if hostBits == 64 {
		low = rand.Uint64()
	} else {
		low = binary.BigEndian.Uint64(b[8:]) | (rand.Uint64() & (1<<hostBits - 1))
	}
	binary.BigEndian.PutUint64(b[8:], low)
	return netip.AddrFrom16(b)
}

// edgeAddress returns address (host:port) with the custom edge's IP in
// place of the host, and whether there is one for it.
func edgeAddress(address string) (string, bool) {
	host, port, err := net.SplitHostPort(address)
	if err != nil {
		return address, false
	}
	a, ok := customEdge(host)
	if !ok {
		return address, false
	}
	return net.JoinHostPort(a.String(), port), true
}
