package daemon

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
)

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
