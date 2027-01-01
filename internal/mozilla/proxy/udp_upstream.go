package proxy

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// udpUpstream keeps the controller's UDP connections, to one server.
type udpUpstream struct {
	// dialMu makes one dial at a time: those waiting then use its connection.
	dialMu sync.Mutex
	mu     sync.Mutex
	conns  []*udpH2Conn
	server string
	// generation changes with reset, so that a dial begun before it is not
	// kept.
	generation int
	closed     bool
	dial       func(*url.URL, time.Duration) (*udpH2Conn, error)
}

// usable returns a connection to server that takes new streams, forgetting
// ended ones and all those to another server.
func (u *udpUpstream) usable(server string) (*udpH2Conn, error) {
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.closed {
		return nil, ErrNoUsableSession
	}
	if u.server != server {
		u.dropLocked()
		u.server = server
	}
	kept := u.conns[:0]
	var found *udpH2Conn
	for _, c := range u.conns {
		if c.ended() {
			continue
		}
		kept = append(kept, c)
		if found == nil && c.usable() {
			found = c
		}
	}
	u.conns = kept
	return found, nil
}

func (u *udpUpstream) dropLocked() {
	u.generation++
	for _, c := range u.conns {
		c.fail(errUDPConnClosed)
	}
	u.conns = nil
}

// conn returns a connection to target that takes new streams, dialing one
// when none does.
func (u *udpUpstream) conn(target *url.URL, timeout time.Duration) (*udpH2Conn, error) {
	if c, err := u.usable(target.Host); c != nil || err != nil {
		return c, err
	}
	u.dialMu.Lock()
	defer u.dialMu.Unlock()
	if c, err := u.usable(target.Host); c != nil || err != nil {
		return c, err
	}
	u.mu.Lock()
	full := len(u.conns) >= udpMaxConns
	generation := u.generation
	u.mu.Unlock()
	if full {
		return nil, errUDPBusy
	}
	dial := u.dial
	if dial == nil {
		dial = dialUDPH2
	}
	c, err := dial(target, timeout)
	if err != nil {
		return nil, err
	}
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.closed || u.generation != generation {
		c.fail(errUDPConnClosed)
		return nil, errUDPConnClosed
	}
	u.conns = append(u.conns, c)
	return c, nil
}

// reset closes the connections, whose flows reopen on their next packets: the
// network changed, or the TUN started and they are not bound outside it.
func (u *udpUpstream) reset() {
	u.mu.Lock()
	defer u.mu.Unlock()
	u.dropLocked()
}

func (u *udpUpstream) close() {
	u.mu.Lock()
	defer u.mu.Unlock()
	u.closed = true
	u.dropLocked()
}

// OpenUDP opens a tunnel for UDP to authority (host:port) through the
// current server, with the current pass; a pass the proxy refuses is
// replaced as for a TCP tunnel.
func (c *Controller) OpenUDP(authority, _ string) (UDPTunnel, error) {
	host, port, err := net.SplitHostPort(authority)
	if err != nil {
		return nil, err
	}
	var lastErr, cause error
	for attempt := 0; attempt <= udpOpenRetries; attempt++ {
		var failedSession *managedSession
		ms, _, release, err := c.acquireSession()
		if err != nil {
			if c.isClosed() {
				return nil, err
			}
			lastErr, cause = err, err
		} else {
			release()
			stream, err := c.openUDPStream(ms, host, port)
			if err == nil {
				stream.traffic = c.noteTraffic
				return stream, nil
			}
			var connectErr *proxyConnectHTTPError
			if !errors.As(err, &connectErr) {
				// The connection failed, or the answer did not come: the
				// next attempt starts on a sound connection.
				lastErr = err
				if errors.Is(err, errUDPBusy) || errors.Is(err, ErrNoUsableSession) {
					return nil, err
				}
				continue
			}
			switch connectErr.statusCode {
			case http.StatusUnauthorized, http.StatusForbidden, http.StatusProxyAuthRequired:
			default:
				return nil, err
			}
			if c.refusedAgain(ms, err) {
				return nil, err
			}
			lastErr, cause = err, err
			failedSession = ms
			c.markSessionUnusable(ms)
		}
		if attempt == udpOpenRetries || c.isClosed() {
			break
		}
		logx.Debug("upstream UDP open failed; rebuilding proxy session attempt=%d err=%s", attempt+1, logx.Err(lastErr))
		if err := c.rebuildSession(failedSession, cause); err != nil {
			lastErr = fmt.Errorf("rebuilding upstream proxy session: %w", err)
		}
	}
	return nil, lastErr
}

// openUDPStream opens a stream with ms's pass, on a connection to the current
// server.
func (c *Controller) openUDPStream(ms *managedSession, host, port string) (*udpH2Stream, error) {
	c.mu.Lock()
	token, target := ms.rawToken, c.proxyURL
	c.mu.Unlock()
	conn, err := c.udp.conn(target, c.timeout)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), udpH2OpenTimeout)
	defer cancel()
	return conn.open(ctx, token, host, port)
}
