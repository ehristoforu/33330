package daemon

import (
	"context"
	"errors"
	"fmt"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/fxa"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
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

func (d *Daemon) addSignedInAccount(email, password string, token *fxa.TokenResponse) (accounts.Account, error) {
	now := time.Now()
	acc, created, err := d.store.Add(email, &fxa.SavedTokens{
		AccessToken:  token.AccessToken,
		RefreshToken: token.RefreshToken,
		Scope:        token.Scope,
		ObtainedAt:   now,
		ExpiresIn:    token.ExpiresIn,
	}, now)
	if err != nil {
		return accounts.Account{}, err
	}
	d.pool.Forget(acc.ID)
	if password != "" {
		if err := d.store.SetPassword(acc.ID, password); err != nil {
			logx.Warn("saving the account password failed account=%s err=%s", logx.Email(acc.Name()), logx.Err(err))
		}
	}
	go d.pool.EnsureDevice(context.Background(), acc.ID)
	if created {
		logx.Info("account added account=%s id=%s", logx.Email(acc.Name()), acc.ID)
	} else {
		logx.Info("account signed in again account=%s id=%s", logx.Email(acc.Name()), acc.ID)
	}
	if err := d.accountsChanged(); err != nil {
		return acc, err
	}
	if err := d.refreshAccountUsage(acc.ID, false); err != nil {
		logx.Debug("reading the new account's quota failed account=%s err=%s", logx.Email(acc.Name()), logx.Err(err))
	}
	return acc, nil
}

func (d *Daemon) removeAccount(id string) error {
	if _, err := d.store.Get(id); err != nil {
		return fmt.Errorf("unknown account %s", id)
	}
	if err := d.store.Remove(id); err != nil {
		return err
	}
	d.pool.Forget(id)
	logx.Info("account removed id=%s", id)
	return d.accountsChanged()
}

func (d *Daemon) setAccountOrder(ids []string) error {
	d.mu.Lock()
	current := make(map[string]config.AccountRef, len(d.cfg.Accounts.Order))
	for _, ref := range d.cfg.Accounts.Order {
		current[ref.ID] = ref
	}
	if len(ids) != len(current) {
		d.mu.Unlock()
		return errors.New("the order must list every account exactly once")
	}
	order := make([]config.AccountRef, 0, len(ids))
	seen := make(map[string]bool, len(ids))
	for _, id := range ids {
		ref, ok := current[id]
		if !ok || seen[id] {
			d.mu.Unlock()
			return errors.New("the order must list every account exactly once")
		}
		seen[id] = true
		order = append(order, ref)
	}
	d.cfg.Accounts.Order = order
	d.mu.Unlock()
	return d.accountsChanged()
}

func (d *Daemon) setAccountEnabled(id string, enabled bool) error {
	d.mu.Lock()
	found := false
	for i := range d.cfg.Accounts.Order {
		if d.cfg.Accounts.Order[i].ID == id {
			d.cfg.Accounts.Order[i].Enabled = enabled
			found = true
		}
	}
	d.mu.Unlock()
	if !found {
		return fmt.Errorf("unknown account %s", id)
	}
	if err := d.saveConfig(); err != nil {
		return err
	}
	return d.accountsChanged()
}

func (d *Daemon) activateAccount(id string) error {
	enabled := false
	for _, ref := range d.config().Accounts.Order {
		if ref.ID == id && ref.Enabled {
			enabled = true
		}
	}
	if !enabled {
		return errors.New("only enabled accounts can be activated")
	}
	if err := d.mgr.Activate(id); err != nil {
		return err
	}
	logx.Info("account activated id=%s", id)
	if e := d.currentEngine(); e != nil && e.hasController() {
		go d.switchAccount(e)
	}
	return nil
}

func (d *Daemon) refreshAccountUsage(id string, manual bool) error {
	if strings.TrimSpace(id) == "" {
		if acc, ok := d.mgr.Active(); ok {
			id = acc.ID
		} else if list, err := d.store.List(); err == nil && len(list) > 0 {
			id = list[0].ID
		}
	}
	if id == "" {
		return errors.New("no accounts")
	}
	acc, err := d.store.Get(id)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.Background(), proxy.PassRenewTimeout)
	defer cancel()
	auth, err := d.pool.AuthFor(acc)
	if err != nil {
		return err
	}
	if auth, err = proxy.FreshRuntimeAuth(ctx, auth); err != nil {
		return err
	}
	fetchUsage := guardian.FetchProxyUsage
	if manual {
		fetchUsage = guardian.RefreshProxyUsage
	}
	usage, err := fetchUsage(ctx, d.config().Network.GuardianEndpoint, auth.Token.AccessToken)
	if err != nil {
		return err
	}
	reading := proxy.AccountUsage(usage)
	if _, err := d.mgr.ObserveUsage(id, reading); err == nil {
		return nil
	}
	return d.store.SaveUsage(id, reading)
}

func (d *Daemon) accountViews() []AccountView {
	list, err := d.store.List()
	if err != nil {
		return []AccountView{}
	}
	byID := make(map[string]accounts.Account, len(list))
	for _, acc := range list {
		byID[acc.ID] = acc
	}
	enabled := make(map[string]bool)
	order := d.config().Accounts.Order
	for _, ref := range order {
		enabled[ref.ID] = ref.Enabled
	}
	activeID := ""
	if acc, ok := d.mgr.Active(); ok {
		activeID = acc.ID
	}
	now := time.Now()
	views := make([]AccountView, 0, len(list))
	seen := make(map[string]bool, len(list))
	appendAccount := func(acc accounts.Account) {
		if seen[acc.ID] {
			return
		}
		seen[acc.ID] = true
		acc = acc.AfterReset(now)
		views = append(views, accountView(acc, acc.ID == activeID, enabled[acc.ID], now))
	}
	for _, ref := range order {
		if acc, ok := byID[ref.ID]; ok {
			appendAccount(acc)
		}
	}
	rest := make([]accounts.Account, 0, len(list))
	for _, acc := range list {
		if !seen[acc.ID] {
			rest = append(rest, acc)
		}
	}
	sort.SliceStable(rest, func(i, j int) bool { return rest[i].AddedAt.Before(rest[j].AddedAt) })
	for _, acc := range rest {
		appendAccount(acc)
	}
	return views
}

func accountView(acc accounts.Account, active, enabled bool, now time.Time) AccountView {
	view := AccountView{
		ID:         acc.ID,
		Email:      acc.Email,
		Label:      acc.Label,
		Name:       acc.Name(),
		Status:     string(acc.Status),
		Reason:     acc.Reason,
		ReasonCode: acc.ReasonCode,
		Active:     active,
		Enabled:    enabled,
		AddedAt:    acc.AddedAt.Format(time.RFC3339),
		RetryAt:    formatTime(acc.RetryAt),
		Usage:      usageViewFromAccount(acc.Usage),
		DeviceID:   acc.DeviceID,
	}
	if acc.Status == accounts.StatusReserved && !acc.RetryAt.IsZero() && now.Before(acc.RetryAt) {
		view.Status = string(accounts.StatusReserved)
	}
	return view
}

func usageViewFromAccount(u *accounts.Usage) *UsageView {
	if u == nil {
		return nil
	}
	view := &UsageView{
		Unlimited:      u.Unlimited,
		LimitBytes:     u.LimitBytes,
		RemainingBytes: u.RemainingBytes,
		UsedBytes:      u.UsedBytes(),
		ResetAt:        formatTime(u.ResetAt),
		CheckedAt:      formatTime(u.CheckedAt),
	}
	if !u.Unlimited && u.LimitBytes > 0 {
		used := u.UsedBytes()
		if used < 0 {
			used = 0
		}
		view.UsedPercent = float64(used) * 100 / float64(u.LimitBytes)
	}
	return view
}

func formatTime(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.UTC().Format(time.RFC3339)
}
