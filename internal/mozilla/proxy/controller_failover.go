package proxy

import (
	"net"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

// currentServer returns the server new sessions are opened to.
func (c *Controller) currentServer() Candidate {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.server
}

// failOver counts err, a failure to open or keep a session on the server
// from, against the transport and then that server, and moves the
// controller to the next transport (transportState.strike), else to
// another server of the location when the failover says so
// (ServerFailover.Failed). It reports whether it moved. renewMu is held.
func (c *Controller) failOver(from Candidate, err error) bool {
	if err == nil || c.isClosed() {
		return false
	}
	// Another transport is tried before another server.
	if c.transports.strike(err) {
		c.redialBackoff.reset()
		return true
	}
	if c.failover == nil {
		return false
	}
	var fallback []Candidate
	if c.fallback != nil {
		fallback = c.fallback()
	}
	next, ok := c.failover.Failed(c.location, fallback, from, err)
	if !ok {
		return false
	}
	target, parseErr := NormalizeURL(next.Addr)
	if parseErr != nil {
		logx.Warn("cannot switch to the next upstream server proxy=%s err=%s", next.Addr, logx.Err(parseErr))
		return false
	}
	c.mu.Lock()
	c.server, c.proxyURL = next, target
	c.mu.Unlock()
	// The new server starts with the quick redial steps.
	c.redialBackoff.reset()
	if c.OnServerSwitched != nil {
		c.OnServerSwitched(next)
	}
	return true
}

// anycastThroughProxy reports whether addr is the recommended location's
// anycast server while a proxy (WARP's, or the user's) carries the
// connections: it then leads to the Fastly site nearest the proxy's egress,
// which can be far from the user (Ghana through WARP), so a stand-in in
// Europe is kept instead of returning to it.
func anycastThroughProxy(addr string) bool {
	if resolver.UpstreamProxy() == "" {
		return false
	}
	host, _, err := net.SplitHostPort(addr)
	return err == nil && isRecommendedHost(host)
}

// returnToLocation moves the controller back to its location's server
// once that is no longer avoided, when the failover took it to a stand-in
// (Fallback). It reports whether it moved. renewMu is held.
func (c *Controller) returnToLocation() bool {
	if c.failover == nil || len(c.location) == 0 || c.isClosed() {
		return false
	}
	from := c.currentServer()
	if inLocation(c.location, from.Addr) {
		return false
	}
	back, ok := pickInFirstCity(c.location, func(cand Candidate) bool { return !c.failover.Avoided(cand.Addr) })
	if !ok || anycastThroughProxy(back.Addr) {
		return false
	}
	target, err := NormalizeURL(back.Addr)
	if err != nil {
		return false
	}
	c.mu.Lock()
	c.server, c.proxyURL = back, target
	c.mu.Unlock()
	c.redialBackoff.reset()
	logx.Info("returning to the location's own server, which failed earlier from=%s to=%s", from.Addr, back.Addr)
	if c.OnServerSwitched != nil {
		c.OnServerSwitched(back)
	}
	return true
}
