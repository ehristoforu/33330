package daemon

import (
	"fmt"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
)

type Daemon struct {
	paths Paths

	store *accounts.Store
	mgr   *accounts.Manager
	pool  *proxy.AccountPool

	failover *proxy.ServerFailover
	signins  *signInRegistry

	networkChanges atomic.Uint64

	mu          sync.Mutex
	cfg         config.Config
	engine      *engine
	signinProxy *signInProxyServer
	countries   []serverlist.Country
	serversAt   time.Time
	ffVersion   string
	ffAt        time.Time
	lastErr     string

	locationsMu sync.Mutex
	connectMu   sync.Mutex
	devicesOnce sync.Once

	stop     chan struct{}
	stopOnce sync.Once
	closed   bool
}

func New(dataDir, listen string) (*Daemon, error) {
	paths, err := NewPaths(dataDir)
	if err != nil {
		return nil, err
	}
	cfg, err := loadConfig(paths)
	if err != nil {
		return nil, err
	}
	if strings.TrimSpace(listen) != "" {
		cfg.Proxy.Listen = strings.TrimSpace(listen)
	}
	store, err := accounts.OpenStore(paths.Dir)
	if err != nil {
		return nil, err
	}
	list, err := store.List()
	if err != nil {
		return nil, err
	}
	enabled, changed := reconcileAccountOrder(&cfg, list)
	if changed {
		if err := saveConfig(paths, cfg); err != nil {
			return nil, err
		}
	}
	mgr, err := accounts.NewManager(store, enabled, accounts.Policy{ThresholdPercent: cfg.Accounts.SwitchThresholdPercent}, paths.State)
	if err != nil {
		return nil, err
	}
	if _, _, err := mgr.SettleActive(); err != nil {
		logx.Warn("settling active account failed err=%s", logx.Err(err))
	}
	d := &Daemon{
		paths:    paths,
		store:    store,
		mgr:      mgr,
		failover: proxy.NewServerFailover(paths.Selection),
		cfg:      cfg,
		stop:     make(chan struct{}),
	}
	d.pool = proxy.NewAccountPool(store, mgr)
	d.signins = newSignInRegistry(d)
	d.loadCachedServerList()
	return d, nil
}

func (d *Daemon) Start() error {
	d.mu.Lock()
	if d.engine != nil {
		d.mu.Unlock()
		return nil
	}
	cfg := d.cfg
	d.mu.Unlock()
	e, err := newEngine(d, cfg)
	if err != nil {
		return err
	}
	signinProxy, err := startSignInProxy()
	if err != nil {
		e.stop()
		return err
	}
	d.mu.Lock()
	if d.engine != nil {
		d.mu.Unlock()
		signinProxy.Close()
		e.stop()
		return nil
	}
	d.engine = e
	d.signinProxy = signinProxy
	d.mu.Unlock()
	return nil
}

func (d *Daemon) Paths() Paths { return d.paths }

func (d *Daemon) Close() {
	d.stopOnce.Do(func() {
		close(d.stop)
		d.mu.Lock()
		d.closed = true
		e := d.engine
		d.engine = nil
		signinProxy := d.signinProxy
		d.signinProxy = nil
		d.mu.Unlock()
		signinProxy.Close()
		if e != nil {
			e.stop()
		}
	})
}

func (d *Daemon) config() config.Config {
	d.mu.Lock()
	defer d.mu.Unlock()
	cfg := d.cfg
	cfg.Accounts.Order = append([]config.AccountRef(nil), d.cfg.Accounts.Order...)
	cfg.DNS.Servers = append([]string(nil), d.cfg.DNS.Servers...)
	return cfg
}

func (d *Daemon) saveConfig() error {
	return saveConfig(d.paths, d.config())
}

func (d *Daemon) currentEngine() *engine {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.engine
}

func (d *Daemon) loadCachedServerList() {
	countries, savedAt, err := serverlist.LoadCache(d.paths.ServerList)
	if err != nil {
		return
	}
	filtered := d.filterLocations(countries, serverlist.DefaultFirefoxVersion)
	d.mu.Lock()
	d.serversAt = savedAt
	d.mu.Unlock()
	if len(filtered) == 0 {
		d.mu.Lock()
		d.countries = countries
		d.mu.Unlock()
	}
}

func (d *Daemon) accountsChanged() error {
	list, err := d.store.List()
	if err != nil {
		return err
	}
	d.mu.Lock()
	enabled, changed := reconcileAccountOrder(&d.cfg, list)
	cfg := d.cfg
	cfg.Accounts.Order = append([]config.AccountRef(nil), d.cfg.Accounts.Order...)
	d.mu.Unlock()
	if changed {
		if err := saveConfig(d.paths, cfg); err != nil {
			return fmt.Errorf("saving account order: %w", err)
		}
	}
	if err := d.mgr.Reload(enabled); err != nil {
		return err
	}
	acc, settled, err := d.mgr.SettleActive()
	if err != nil {
		logx.Warn("making an account the active one failed err=%s", logx.Err(err))
	} else if settled {
		logx.Info("account is now the active one account=%s id=%s", logx.Email(acc.Name()), acc.ID)
	}
	e := d.currentEngine()
	if e != nil && e.hasController() {
		go d.switchAccount(e)
	}
	return nil
}

func (d *Daemon) switchAccount(e *engine) {
	c := e.currentController()
	if c == nil {
		return
	}
	if err := c.SwitchAccountNow(); err != nil {
		logx.Warn("switching account failed: %s", logx.Err(err))
	}
}
