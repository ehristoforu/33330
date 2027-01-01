package proxy

import (
	"net/netip"
	"net/url"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/resolver"
)

const maxOpenTunnelRebuildRetries = 3

type managedSession struct {
	session   proxySession
	rawToken  string
	expiresAt time.Time
	refs      int
	accepting bool
	// afterRefusal: the pass was fetched because Guardian refused the one
	// before (refusedAgain); a renewed pass clears it.
	afterRefusal bool
	// server is the address of the proxy server the session is on, and
	// edge the spare address it was dialed at (invalid: the server's own).
	server string
	edge   netip.Addr
	// tried is set once a tunnel was asked of the session, and opened once
	// one opened: tried and never opened, its address may carry the
	// handshake and nothing more (stallEdge).
	tried, opened atomic.Bool
	// reported is set once a tunnel's failure on the session was logged.
	reported bool
}

type ControllerConfig struct {
	Guardian string
	ProxyURL *url.URL
	Timeout  time.Duration
	Auth     *runtimeAuth
	Pass     *guardian.ProxyPassInfo
	// Transports are the transports to try, the first first
	// (TransportOrder); empty is HTTP/2 then HTTP/1.1.
	Transports []string
	// WarpOnly opens every tunnel through WARP alone, not Mozilla
	// (warp_session.go); Pass is then only a placeholder.
	WarpOnly   bool
	Sessions   int
	StatusFile string
	Accounts   *AccountPool // optional; multi-account mode with threshold failover
	// ChosenLocation is set when the user chose the location (a country,
	// not the recommended location or the fastest one): a refusal that a
	// new pass does not cure is then reported as LocationRefusedError.
	ChosenLocation bool
	// Server is the server ProxyURL points to, with its location data.
	Server Candidate
	// Location lists the servers of the selected location
	// (LocationCandidates), and Failover moves the upstream among them
	// when Server keeps failing. Both are unset for a server set by hand.
	Location []Candidate
	Failover *ServerFailover
	// Fallback, when set, lists the stand-ins for a location with no other
	// server to fail over to (the recommended location), asked when the
	// failover needs them.
	Fallback func() []Candidate
}

type Controller struct {
	// OnSessionRebuilt, when set, runs after a failed upstream session was
	// replaced by a new one.
	OnSessionRebuilt func()
	// OnServerSwitched, when set, runs (renewMu held) after the failover
	// moved the upstream to another server of the location.
	OnServerSwitched func(Candidate)

	guardian string
	timeout  time.Duration
	// chosenLocation is ControllerConfig.ChosenLocation.
	chosenLocation bool
	// location and failover are ControllerConfig.Location and Failover.
	location []Candidate
	failover *ServerFailover
	fallback func() []Candidate

	sessionFactory func(token string) (proxySession, error)
	refreshSession func() error
	accounts       *AccountPool
	// udp holds the connections that carry UDP (udp.go), opened when a client
	// first sends some.
	udp udpUpstream

	// trafficSinceCheck counts tunnel bytes since the last quota check;
	// crossing usageProbeBytes requests an early check on quotaCheckNow.
	trafficSinceCheck atomic.Int64
	// trafficSinceReading counts tunnel bytes since the quota in usage was
	// read: setUsage resets it together with usage, under mu, and
	// nearSwitch adds it to that reading.
	trafficSinceReading atomic.Int64
	quotaCheckNow       chan struct{}

	renewMu    sync.Mutex
	mu         sync.Mutex
	auth       *runtimeAuth
	current    *managedSession
	statusFile string
	closed     bool
	done       chan struct{}
	// server is the proxy server new sessions are opened to (guarded by
	// mu; sessionFactory dials proxyURL); the failover changes both.
	server   Candidate
	proxyURL *url.URL

	// Guarded by mu: the latest quota state and the outcome of the last
	// renewal, reported in the status file without any secret.
	usage          *guardian.ProxyUsage
	lastError      string
	lastRenewalErr error
	nextAttemptAt  time.Time
	lastRenewalAt  time.Time

	// The spacing of tunnel-triggered rebuilds: redials with the current
	// pass, and new passes.
	redialBackoff rebuildBackoff
	passBackoff   rebuildBackoff

	// transports is the transport in use and the ones to try after it.
	transports *transportState
	// warpOnly: tunnels go through WARP alone, with no pass to renew.
	warpOnly bool

	closeOnce sync.Once
	closeErr  error
}

// Transport is the transport the controller uses now (TransportH2, ...).
func (c *Controller) Transport() string { return c.transports.current() }

// Transports is the order a later controller tries, starting at the one in
// use now.
func (c *Controller) Transports() []string { return c.transports.fromCurrent() }

// ResetTransport goes back to the user's transport for the next session:
// on another network, it may connect again.
func (c *Controller) ResetTransport() { c.transports.reset() }

func NewController(cfg ControllerConfig) (*Controller, error) {
	// The custom and spare edges are for the recommended location's servers.
	noteRecommended(cfg.ProxyURL, cfg.Server.IsRecommended())
	transports := newTransportState(cfg.Transports)
	baseFactory := func(target *url.URL, token string) (proxySession, error) {
		if cfg.WarpOnly {
			return warpSession{}, nil
		}
		switch transports.current() {
		case TransportH3:
			// QUIC would go straight to Guardian, around WARP or the
			// user's proxy, whose SOCKS5 connections are TCP.
			if resolver.UpstreamProxy() != "" {
				return nil, errH3ThroughProxy
			}
			return newH3ProxySession(target, token, cfg.Timeout)
		case TransportH1:
			return newH1ProxySession(target, token, cfg.Timeout)
		}
		return newH2ProxySession(target, token, cfg.Timeout)
	}
	sessions := cfg.Sessions
	if sessions < 1 {
		sessions = defaultUpstreamConnections
	}
	// A pool stays on the server it was made for: after a failover, the
	// slots it replenishes belong to a session being drained.
	factory := func(target *url.URL, token string) (proxySession, error) {
		if sessions == 1 {
			return baseFactory(target, token)
		}
		var tokenMu sync.RWMutex
		createToken := token
		return newProxySessionPool(sessions, func() (proxySession, error) {
			tokenMu.RLock()
			currentToken := createToken
			tokenMu.RUnlock()
			return baseFactory(target, currentToken)
		}, func(newToken string) {
			tokenMu.Lock()
			createToken = newToken
			tokenMu.Unlock()
		})
	}

	session, err := factory(cfg.ProxyURL, cfg.Pass.RawToken)
	for err != nil && transports.advance(err) {
		session, err = factory(cfg.ProxyURL, cfg.Pass.RawToken)
	}
	if err != nil {
		return nil, err
	}

	server := cfg.Server
	if server.Addr == "" {
		server.Addr = cfg.ProxyURL.Host
	}
	controller := &Controller{
		guardian:       cfg.Guardian,
		proxyURL:       cfg.ProxyURL,
		server:         server,
		timeout:        cfg.Timeout,
		auth:           cfg.Auth,
		statusFile:     cfg.StatusFile,
		accounts:       cfg.Accounts,
		chosenLocation: cfg.ChosenLocation,
		location:       cfg.Location,
		failover:       cfg.Failover,
		transports:     transports,
		warpOnly:       cfg.WarpOnly,
		fallback:       cfg.Fallback,
		quotaCheckNow:  make(chan struct{}, 1),
		done:           make(chan struct{}),
		usage:          cfg.Pass.Usage,
		current: &managedSession{
			session:   session,
			rawToken:  cfg.Pass.RawToken,
			expiresAt: cfg.Pass.ExpiresAt(),
			accepting: true,
			server:    server.Addr,
			edge:      sessionEdge(server.Addr),
		},
	}
	controller.sessionFactory = func(token string) (proxySession, error) {
		controller.mu.Lock()
		target := controller.proxyURL
		controller.mu.Unlock()
		return factory(target, token)
	}
	controller.writeStatus("startup")
	return controller, nil
}
