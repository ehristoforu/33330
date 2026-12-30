package daemon

type UsageView struct {
	Unlimited      bool    `json:"unlimited"`
	LimitBytes     int64   `json:"limit_bytes"`
	RemainingBytes int64   `json:"remaining_bytes"`
	UsedBytes      int64   `json:"used_bytes"`
	UsedPercent    float64 `json:"used_percent"`
	ResetAt        string  `json:"reset_at,omitempty"`
	CheckedAt      string  `json:"checked_at,omitempty"`
}

type AccountView struct {
	ID         string     `json:"id"`
	Email      string     `json:"email"`
	Label      string     `json:"label,omitempty"`
	Name       string     `json:"name"`
	Status     string     `json:"status"`
	Reason     string     `json:"reason,omitempty"`
	ReasonCode string     `json:"reason_code,omitempty"`
	Active     bool       `json:"active"`
	Enabled    bool       `json:"enabled"`
	AddedAt    string     `json:"added_at"`
	RetryAt    string     `json:"retry_at,omitempty"`
	Usage      *UsageView `json:"usage,omitempty"`
	DeviceID   string     `json:"device_id,omitempty"`
}

type ServerView struct {
	Addr        string `json:"addr"`
	CountryName string `json:"country_name"`
	CountryCode string `json:"country_code"`
	CityName    string `json:"city_name"`
	CityCode    string `json:"city_code"`
	Recommended bool   `json:"recommended"`
}

type CountryView struct {
	Code  string `json:"code"`
	Name  string `json:"name"`
	Count int    `json:"count"`
}

type ServerListView struct {
	UpdatedAt string        `json:"updated_at,omitempty"`
	Countries []CountryView `json:"countries"`
	Servers   []ServerView  `json:"servers"`
	Selected  string        `json:"selected,omitempty"`
}

type EngineView struct {
	Running             bool     `json:"running"`
	Listen              string   `json:"listen,omitempty"`
	Connected           bool     `json:"connected"`
	Transport           string   `json:"transport,omitempty"`
	Transports          []string `json:"transports,omitempty"`
	Server              string   `json:"server,omitempty"`
	Country             string   `json:"country,omitempty"`
	CountryName         string   `json:"country_name,omitempty"`
	CityName            string   `json:"city_name,omitempty"`
	SelectionSource     string   `json:"selection_source,omitempty"`
	LastError           string   `json:"last_error,omitempty"`
	ActiveAccount       string   `json:"active_account,omitempty"`
	ProxyPassExpiresAt  string   `json:"proxy_pass_expires_at,omitempty"`
	SecondsUntilExpiry  int64    `json:"seconds_until_expiry"`
	Accepting           bool     `json:"accepting"`
	QuotaUnlimited      bool     `json:"quota_unlimited"`
	QuotaLimitBytes     *int64   `json:"quota_limit_bytes,omitempty"`
	QuotaRemainingBytes *int64   `json:"quota_remaining_bytes,omitempty"`
	QuotaResetAt        string   `json:"quota_reset_at,omitempty"`
	OpenConnections     int      `json:"open_connections"`
	InUse               int      `json:"in_use"`
	StartedAt           string   `json:"started_at,omitempty"`
	UpdatedAt           string   `json:"updated_at,omitempty"`
}

type StateView struct {
	Config          ConfigView     `json:"config"`
	Accounts        []AccountView  `json:"accounts"`
	ActiveAccountID string         `json:"active_account_id,omitempty"`
	Engine          EngineView     `json:"engine"`
	ServerList      ServerListView `json:"server_list"`
	SignIn          *signInView    `json:"signin,omitempty"`
	SignInProxy     string         `json:"signin_proxy,omitempty"`
}

type ConnectRequest struct {
	TimeoutSeconds int `json:"timeout_seconds,omitempty"`
}

type NetworkRequest struct {
	Connected  bool     `json:"connected"`
	DNSServers []string `json:"dns_servers,omitempty"`
}

type AccountIDRequest struct {
	ID string `json:"id"`
}

type AccountEnabledRequest struct {
	ID      string `json:"id"`
	Enabled bool   `json:"enabled"`
}

type AccountOrderRequest struct {
	IDs []string `json:"ids"`
}

type QuotaRefreshRequest struct {
	ID string `json:"id,omitempty"`
}

type SignInStartRequest struct {
	Email    string `json:"email"`
	Password string `json:"password"`
}

type SignInBrowserRequest struct {
	Email        string `json:"email"`
	SessionToken string `json:"session_token"`
}

type SignInAnswerRequest struct {
	ID     string `json:"id"`
	Answer string `json:"answer"`
}

type SignInIDRequest struct {
	ID string `json:"id"`
}

func (e *engine) view() EngineView {
	e.mu.Lock()
	startedAt := e.startedAt
	listen := e.addr
	transport := e.transport
	selected := e.selected
	lastError := e.lastError
	inUse := e.inUse
	stopped := e.stopped
	c := e.controller
	e.mu.Unlock()

	view := EngineView{
		Running:         !stopped && listen != "",
		Listen:          listen,
		Transport:       transport,
		Server:          selected.Addr,
		Country:         selected.CountryCode,
		CountryName:     selected.CountryName,
		CityName:        selected.CityName,
		SelectionSource: e.selectionSource,
		LastError:       lastError,
		InUse:           inUse,
		StartedAt:       formatTime(startedAt),
	}
	if c != nil {
		status := c.CurrentStatus("")
		view.Connected = true
		view.Transport = c.Transport()
		view.Transports = c.Transports()
		view.ActiveAccount = status.ActiveAccount
		view.ProxyPassExpiresAt = status.ProxyPassExpiresAt
		view.SecondsUntilExpiry = status.SecondsUntilExpiry
		view.Accepting = status.Accepting
		view.QuotaUnlimited = status.QuotaUnlimited
		if status.QuotaLimitBytes != nil {
			limit := *status.QuotaLimitBytes
			view.QuotaLimitBytes = &limit
		}
		if status.QuotaRemainingBytes != nil {
			remaining := *status.QuotaRemainingBytes
			view.QuotaRemainingBytes = &remaining
		}
		view.QuotaResetAt = status.QuotaResetAt
		view.UpdatedAt = status.UpdatedAt
		if status.LastError != "" {
			view.LastError = status.LastError
		}
	}
	if e.socks != nil && e.socks.Conns != nil {
		for _, conn := range e.socks.Conns.List() {
			if conn.End.IsZero() {
				view.OpenConnections++
			}
		}
	}
	return view
}

func (d *Daemon) stateView() StateView {
	cfg := d.config()
	activeID := ""
	if acc, ok := d.mgr.Active(); ok {
		activeID = acc.ID
	}
	view := StateView{
		Config:          configView(cfg),
		Accounts:        d.accountViews(),
		ActiveAccountID: activeID,
		ServerList:      d.serverListView(),
	}
	if e := d.currentEngine(); e != nil {
		view.Engine = e.view()
	}
	if latest := d.signins.latest(); latest != nil {
		view.SignIn = latest
	}
	d.mu.Lock()
	if d.signinProxy != nil {
		view.SignInProxy = d.signinProxy.addr
	}
	d.mu.Unlock()
	return view
}
