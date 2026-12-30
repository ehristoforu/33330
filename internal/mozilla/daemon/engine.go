package daemon

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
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

func (e *engine) connect(ctx context.Context) error {
	e.d.connectMu.Lock()
	defer e.d.connectMu.Unlock()
	if e.hasController() {
		return nil
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	cfg := e.d.config()
	countries, listErr := e.d.refreshLocations(ctx, false)
	if listErr != nil {
		logx.Debug("server list unavailable for selection err=%s", logx.Err(listErr))
	}
	if len(countries) == 0 && strings.TrimSpace(cfg.Proxy.Server) == "" {
		err := listErr
		if err == nil {
			err = errors.New("server list is empty")
		}
		e.setError(err)
		return fmt.Errorf("server list: %w", err)
	}

	passCtx, cancelPass := context.WithTimeout(ctx, proxy.PassRenewTimeout)
	auth, pass, err := e.d.pool.AcquirePass(passCtx, cfg.Network.GuardianEndpoint)
	cancelPass()
	if err != nil {
		e.setError(err)
		return err
	}
	proxy.LogPassTimeCorrection(pass)

	server := strings.TrimSpace(cfg.Proxy.Server)
	country := strings.TrimSpace(cfg.Proxy.Country)
	if strings.EqualFold(country, proxy.FastestCountry) {
		country = ""
	}
	selected, fromState, err := proxy.ResolveWithStateAndCountry(server, country, countries, e.d.paths.Selection, e.d.failover.Avoided)
	if err != nil {
		e.setError(err)
		return fmt.Errorf("selecting proxy: %w", err)
	}
	proxyURL, err := proxy.NormalizeURL(selected.Addr)
	if err != nil {
		e.setError(err)
		return fmt.Errorf("invalid proxy %q: %w", selected.Addr, err)
	}
	var fallbackFn func() []proxy.Candidate
	if server == "" && country == "" {
		fallbackFn = func() []proxy.Candidate { return recommendedFallbacks(countries) }
	}
	cc := proxy.ControllerConfig{
		Guardian:       cfg.Network.GuardianEndpoint,
		ProxyURL:       proxyURL,
		Timeout:        config.ConnectTimeout,
		Auth:           auth,
		Pass:           pass,
		Transports:     proxy.TransportOrder(configuredTransport(cfg)),
		Sessions:       cfg.Proxy.UpstreamConnections,
		StatusFile:     e.d.paths.Status,
		Accounts:       e.d.pool,
		ChosenLocation: chosenCountry(cfg.Proxy),
		Server:         selected,
	}
	if server == "" {
		cc.Location = proxy.LocationCandidates(countries, country)
		cc.Failover = e.d.failover
		cc.Fallback = fallbackFn
	}
	controller, err := proxy.NewController(cc)
	if err != nil {
		if next, ok := e.d.failover.Failed(cc.Location, fallbackList(cc.Fallback), selected, err); ok {
			logx.Info("upstream server failed to connect; next server selected from=%s to=%s", selected.Addr, next.Addr)
		}
		e.setError(err)
		return fmt.Errorf("establishing upstream proxy session: %w", err)
	}
	controller.OnSessionRebuilt = func() {
		logx.Info("upstream proxy session rebuilt")
	}
	controller.OnServerSwitched = func(next proxy.Candidate) {
		e.mu.Lock()
		e.selected = next
		e.selectionSource = "server_failover"
		e.mu.Unlock()
		logx.Info("upstream server switched to=%s", next.Addr)
	}
	if server == "" {
		if err := proxy.SaveSelection(e.d.paths.Selection, selected); err != nil {
			logx.Warn("saving proxy selection failed path=%s err=%s", e.d.paths.Selection, logx.Err(err))
		}
	}
	source := selectionSource(server, country, fromState, selected)
	e.mu.Lock()
	if e.stopped {
		e.mu.Unlock()
		_ = controller.Close()
		return errors.New("proxy stopped")
	}
	e.controller = controller
	e.selected = selected
	e.selectionSource = source
	e.lastError = ""
	e.lastUsed = time.Now()
	e.mu.Unlock()
	go controller.RunRenewalLoop()
	go controller.RunQuotaMonitorLoop()
	e.d.devicesOnce.Do(func() {
		go e.d.pool.EnsureDevices(context.Background())
	})
	logx.Info("connected to Guardian upstream=%s location=%s selection_source=%s transport=%s account=%s proxy_pass_exp=%s",
		selected.Addr, selected.CountryCodeOrUnknown(), source, controller.Transport(),
		logx.Email(e.d.pool.ActiveName()), pass.ExpiresAt().Format(time.RFC3339))
	return nil
}

func chosenCountry(p config.Proxy) bool {
	country := strings.TrimSpace(p.Country)
	return strings.TrimSpace(p.Server) == "" && country != "" && !strings.EqualFold(country, proxy.FastestCountry)
}

func selectionSource(server, country string, fromState bool, selected proxy.Candidate) string {
	switch {
	case server != "":
		return "configured_proxy"
	case fromState:
		return "persisted"
	case country != "":
		return "configured_country"
	case selected.IsRecommended():
		return "recommended_location"
	default:
		return "single_available_location"
	}
}

func fallbackList(fn func() []proxy.Candidate) []proxy.Candidate {
	if fn == nil {
		return nil
	}
	return fn()
}

var recommendedFallbackCountries = []string{"NL", "DE", "BE", "FR", "GB", "AT"}

func recommendedFallbacks(countries []serverlist.Country) []proxy.Candidate {
	var out []proxy.Candidate
	seen := make(map[string]bool)
	locations := 0
	for _, code := range recommendedFallbackCountries {
		if seen[code] {
			continue
		}
		seen[code] = true
		servers := proxy.LocationCandidates(countries, code)
		if len(servers) == 0 {
			continue
		}
		out = append(out, servers...)
		locations++
		if locations == 3 {
			break
		}
	}
	return out
}

type engineOpener struct{ e *engine }

func (o *engineOpener) OpenTunnel(authority string) (net.Conn, error) {
	return o.OpenTunnelForClient(authority, "")
}

func (o *engineOpener) OpenTunnelForClient(authority, clientKey string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), proxy.PassRenewTimeout)
	defer cancel()
	c, release, err := o.e.use(ctx)
	if err != nil {
		return nil, err
	}
	var conn net.Conn
	if clientKey != "" {
		conn, err = c.OpenTunnelForClient(authority, clientKey)
	} else {
		conn, err = c.OpenTunnel(authority)
	}
	if err != nil {
		release()
		return nil, err
	}
	return wrapReleasingConn(conn, release), nil
}

func (o *engineOpener) OpenUDP(authority, clientKey string) (proxy.UDPTunnel, error) {
	ctx, cancel := context.WithTimeout(context.Background(), proxy.PassRenewTimeout)
	defer cancel()
	c, release, err := o.e.use(ctx)
	if err != nil {
		return nil, err
	}
	tunnel, err := c.OpenUDP(authority, clientKey)
	if err != nil {
		release()
		return nil, err
	}
	return &releasingUDPTunnel{UDPTunnel: tunnel, release: release}, nil
}

type releasingConn struct {
	net.Conn
	release func()
	once    sync.Once
}

func (c *releasingConn) Close() error {
	err := c.Conn.Close()
	c.once.Do(c.release)
	return err
}

type halfClosingReleasingConn struct{ *releasingConn }

func (c halfClosingReleasingConn) CloseWrite() error {
	return c.Conn.(interface{ CloseWrite() error }).CloseWrite()
}

func wrapReleasingConn(conn net.Conn, release func()) net.Conn {
	r := &releasingConn{Conn: conn, release: release}
	if _, ok := conn.(interface{ CloseWrite() error }); ok {
		return halfClosingReleasingConn{r}
	}
	return r
}

type releasingUDPTunnel struct {
	proxy.UDPTunnel
	release func()
	once    sync.Once
}

func (t *releasingUDPTunnel) Close() error {
	err := t.UDPTunnel.Close()
	t.once.Do(t.release)
	return err
}
