package daemon

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
)

type engine struct {
	d         *Daemon
	listener  net.Listener
	socks     *proxy.SOCKSServer
	routed    *proxy.RoutedOpener
	opener    *engineOpener
	addr      string
	transport string

	mu              sync.Mutex
	controller      *proxy.Controller
	selected        proxy.Candidate
	selectionSource string
	lastError       string
	inUse           int
	lastUsed        time.Time
	stopped         bool
	startedAt       time.Time
}

func newEngine(d *Daemon, cfg config.Config) (*engine, error) {
	ln, err := net.Listen("tcp", cfg.Proxy.Listen)
	if err != nil {
		return nil, fmt.Errorf("listening on %s: %w", cfg.Proxy.Listen, err)
	}
	e := &engine{
		d:         d,
		listener:  ln,
		addr:      ln.Addr().String(),
		transport: configuredTransport(cfg),
		lastUsed:  time.Now(),
		startedAt: time.Now(),
	}
	e.opener = &engineOpener{e: e}
	e.routed = proxy.NewRoutedOpener(e.opener)
	socks := proxy.NewSOCKSServer(e.routed, config.HandshakeTimeout, config.IdleTimeout, cfg.Proxy.MaxConnections)
	socks.Auth = proxy.SOCKSCredentials(cfg.Proxy.Username, cfg.Proxy.Password)
	socks.Notices = &proxy.Notices{}
	socks.Conns = &proxy.Connections{}
	socks.Transport = e.currentTransport
	e.socks = socks
	go proxy.ServeSOCKS(ln, socks)
	go e.sleepLoop()
	if err := proxy.WriteIdleStatus(d.paths.Status, proxy.StatusSleeping); err != nil {
		logx.Warn("writing status file failed path=%s err=%s", d.paths.Status, logx.Err(err))
	}
	logx.Info("SOCKS5 proxy started listen=%s transport=%s", e.addr, e.transport)
	return e, nil
}

func configuredTransport(cfg config.Config) string {
	t := cfg.Proxy.Transport
	if t == "" {
		t = proxy.TransportH2
	}
	if cfg.Network.UpstreamProxyInUse() != "" && t == proxy.TransportH3 {
		return proxy.TransportH2
	}
	return t
}

func (e *engine) currentTransport() string {
	if c := e.currentController(); c != nil {
		return c.Transport()
	}
	return e.transport
}

func (e *engine) currentController() *proxy.Controller {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.controller
}

func (e *engine) hasController() bool {
	return e.currentController() != nil
}

func (e *engine) setError(err error) {
	msg := ""
	if err != nil {
		msg = logx.Err(err)
	}
	e.mu.Lock()
	e.lastError = msg
	e.mu.Unlock()
}

func (e *engine) stop() {
	e.mu.Lock()
	if e.stopped {
		e.mu.Unlock()
		return
	}
	e.stopped = true
	c := e.controller
	e.controller = nil
	e.mu.Unlock()
	if e.listener != nil {
		_ = e.listener.Close()
	}
	if c != nil {
		_ = c.Close()
	}
	if e.routed != nil {
		e.routed.Close()
	}
	if err := proxy.WriteIdleStatus(e.d.paths.Status, proxy.StatusClosed); err != nil {
		logx.Warn("writing status file failed path=%s err=%s", e.d.paths.Status, logx.Err(err))
	}
}

func (e *engine) sleepLoop() {
	ticker := time.NewTicker(30 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-e.d.stop:
			return
		case <-ticker.C:
			e.sleepIfIdle()
		}
	}
}

func (e *engine) sleepIfIdle() {
	limit := e.d.config().Proxy.IdleSleep.Duration()
	if limit <= 0 {
		return
	}
	e.mu.Lock()
	if e.controller == nil || e.inUse > 0 || time.Since(e.lastUsed) < limit {
		e.mu.Unlock()
		return
	}
	c := e.controller
	e.controller = nil
	e.mu.Unlock()
	if c != nil {
		_ = c.Close()
		_ = proxy.WriteIdleStatus(e.d.paths.Status, proxy.StatusSleeping)
		logx.Info("no connection through Guardian for %s; the proxy sleeps until the next connection", limit)
	}
}

func (e *engine) releaseFunc() func() {
	var once sync.Once
	return func() {
		once.Do(func() {
			e.mu.Lock()
			if e.inUse > 0 {
				e.inUse--
			}
			e.lastUsed = time.Now()
			e.mu.Unlock()
		})
	}
}

func (e *engine) use(ctx context.Context) (*proxy.Controller, func(), error) {
	e.mu.Lock()
	if e.controller != nil {
		e.inUse++
		e.lastUsed = time.Now()
		c := e.controller
		e.mu.Unlock()
		return c, e.releaseFunc(), nil
	}
	e.mu.Unlock()
	if err := e.connect(ctx); err != nil {
		return nil, nil, err
	}
	e.mu.Lock()
	if e.controller == nil {
		e.mu.Unlock()
		return nil, nil, errors.New("proxy is not connected")
	}
	e.inUse++
	e.lastUsed = time.Now()
	c := e.controller
	e.mu.Unlock()
	return c, e.releaseFunc(), nil
}

func (d *Daemon) Connect(ctx context.Context) error {
	e := d.currentEngine()
	if e == nil {
		return errors.New("proxy is not started")
	}
	return e.connect(ctx)
}

func (d *Daemon) Disconnect() {
	e := d.currentEngine()
	if e == nil {
		return
	}
	d.connectMu.Lock()
	defer d.connectMu.Unlock()
	e.mu.Lock()
	c := e.controller
	e.controller = nil
	e.lastError = ""
	e.mu.Unlock()
	if c != nil {
		_ = c.Close()
		if err := proxy.WriteIdleStatus(d.paths.Status, proxy.StatusSleeping); err != nil {
			logx.Warn("writing status file failed path=%s err=%s", d.paths.Status, logx.Err(err))
		}
	}
}
