package proxy

import (
	"errors"
	"fmt"
	"net"
	"net/http"
	"strings"
	"sync"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

func (c *Controller) OpenTunnel(authority string) (net.Conn, error) {
	return c.openTunnel(authority, "")
}

func (c *Controller) OpenTunnelForClient(authority, clientKey string) (net.Conn, error) {
	return c.openTunnel(authority, clientKey)
}

func (c *Controller) openTunnel(authority, clientKey string) (net.Conn, error) {
	// cause is the session's failure that rebuilds answer; lastErr may also
	// be a rebuild's own error.
	var lastErr, cause error
	for attempt := 0; attempt <= maxOpenTunnelRebuildRetries; attempt++ {
		var failedSession *managedSession
		ms, session, release, err := c.acquireSession()
		if err != nil {
			if c.isClosed() {
				return nil, err
			}
			if !errors.Is(err, ErrNoUsableSession) || lastErr == nil {
				lastErr = err
			}
			if cause == nil {
				cause = err
			}
		} else if !isSessionAlive(session) {
			// The keepalive already saw this session die; rebuild it instead of
			// spending a request to rediscover that.
			lastErr = errProxySessionUnhealthy
			cause = lastErr
			failedSession = ms
			c.markSessionUnusable(ms)
			release()
		} else {
			var conn net.Conn
			ms.tried.Store(true)
			if affinitySession, ok := session.(clientAffinityTunnelOpener); ok {
				conn, err = affinitySession.OpenTunnelForClient(authority, clientKey)
			} else {
				conn, err = session.OpenTunnel(authority)
			}
			if err == nil {
				ms.opened.Store(true)
				c.redialBackoff.opened()
				c.passBackoff.opened()
				c.failover.Worked(ms.server)
				c.transports.worked()
				return &managedTunnelConn{
					Conn:    conn,
					release: release,
					traffic: c.noteTraffic,
				}, nil
			}
			// Through WARP alone there is no session to rebuild: one
			// destination WARP refused fails alone, and WARP brings itself
			// back up.
			if !shouldRebuildProxySession(err) || c.warpOnly {
				release()
				return nil, err
			}
			if c.refusedAgain(ms, err) {
				release()
				if c.chosenLocation {
					err = &LocationRefusedError{Err: err}
				}
				return nil, err
			}
			lastErr = err
			cause = err
			failedSession = ms
			c.markSessionUnusable(ms)
			release()
		}

		if attempt == maxOpenTunnelRebuildRetries || c.isClosed() {
			break
		}

		// Every tunnel open when a session dies fails at once: the first
		// tells, the others would repeat it. A session this program closed
		// (after "upstream connection lost", or found unhealthy) was told
		// already.
		if c.firstToReport(failedSession) && !closedByUs(lastErr) {
			logx.Warn("upstream tunnel open failed; rebuilding proxy session err=%s", logx.Err(lastErr))
		} else {
			logx.Debug("upstream tunnel open failed; rebuilding proxy session attempt=%d max=%d err=%s", attempt+1, maxOpenTunnelRebuildRetries, logx.Err(lastErr))
		}
		c.noteDeadPath(failedSession, cause)
		if err := c.rebuildSession(failedSession, cause); err != nil {
			lastErr = fmt.Errorf("rebuilding upstream proxy session: %w", err)
		}
	}
	return nil, lastErr
}

// noteDeadPath tells the spare addresses (stallEdge) about a session that
// failed before any tunnel opened on it and without an answer of the
// proxy's (a timeout, a reset, an unanswered keepalive): its address lets
// the handshake through and stalls what follows, so the redial goes to
// another. A refusal (an HTTP status) is an answer: the path works.
func (c *Controller) noteDeadPath(ms *managedSession, cause error) {
	if ms == nil || !ms.tried.Load() || ms.opened.Load() || c.warpOnly || cause == nil {
		return
	}
	var answered *proxyConnectHTTPError
	if errors.As(cause, &answered) || errors.Is(cause, ErrNoUsableSession) || closedByUs(cause) {
		return
	}
	stallEdge(ms.server, ms.edge)
}

// firstToReport reports whether the caller is the first to report ms's
// failure.
func (c *Controller) firstToReport(ms *managedSession) bool {
	if ms == nil {
		return false
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	first := !ms.reported
	ms.reported = true
	return first
}

// refusedAgain reports a CONNECT 403 or 407 on a session whose pass was
// fetched because Guardian refused the one before: a new pass would be
// refused too (a location the account may not use, or a refused
// destination), so the client gets the refusal and the session goes on
// serving the others.
func (c *Controller) refusedAgain(ms *managedSession, err error) bool {
	var connectErr *proxyConnectHTTPError
	if !errors.As(err, &connectErr) ||
		(connectErr.statusCode != http.StatusForbidden && connectErr.statusCode != http.StatusProxyAuthRequired) {
		return false
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return ms.afterRefusal
}

func (c *Controller) isClosed() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.closed
}

type managedTunnelConn struct {
	net.Conn
	release func()
	traffic func(int)
	once    sync.Once
}

func (c *managedTunnelConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	if c.traffic != nil {
		c.traffic(n)
	}
	return n, err
}

func (c *managedTunnelConn) Write(p []byte) (int, error) {
	n, err := c.Conn.Write(p)
	if c.traffic != nil {
		c.traffic(n)
	}
	return n, err
}

func (c *managedTunnelConn) Close() error {
	var err error
	c.once.Do(func() {
		err = c.Conn.Close()
		if c.release != nil {
			c.release()
		}
	})
	return err
}

func (c *managedTunnelConn) CloseRead() error {
	if closeReader, ok := c.Conn.(interface{ CloseRead() error }); ok {
		return closeReader.CloseRead()
	}
	return nil
}

func (c *managedTunnelConn) CloseWrite() error {
	if closeWriter, ok := c.Conn.(interface{ CloseWrite() error }); ok {
		return closeWriter.CloseWrite()
	}
	return nil
}

// closedByUs reports whether err is a session this program closed or
// found unhealthy itself, which was logged when it did.
func closedByUs(err error) bool {
	return errors.Is(err, errProxySessionUnhealthy) ||
		err != nil && strings.Contains(err.Error(), "client connection force closed")
}
