package daemon

import (
	"context"
	"errors"
	"sort"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
)

const serverListFreshFor = 24 * time.Hour

func (d *Daemon) knownFirefoxVersion() string {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.ffVersion == "" {
		return serverlist.DefaultFirefoxVersion
	}
	return d.ffVersion
}

func (d *Daemon) firefoxVersion(ctx context.Context) string {
	d.mu.Lock()
	version, at := d.ffVersion, d.ffAt
	d.mu.Unlock()
	if version != "" && time.Since(at) < 12*time.Hour {
		return version
	}
	vctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	latest, err := serverlist.LatestFirefoxVersion(vctx)
	cancel()
	switch {
	case err == nil && latest != "":
		version = latest
	case version == "":
		version = serverlist.DefaultFirefoxVersion
	}
	d.mu.Lock()
	d.ffVersion, d.ffAt = version, time.Now()
	d.mu.Unlock()
	return version
}

func (d *Daemon) filterLocations(countries []serverlist.Country, version string) []serverlist.Country {
	filtered, dropped := serverlist.Filter(countries, serverlist.Environment{FirefoxVersion: version})
	for _, record := range dropped {
		logx.Debug("server-list record skipped country_code=%s filter=%q reason=%s", record.Code, record.Expression, record.Reason)
	}
	if len(filtered) > 0 {
		d.mu.Lock()
		d.countries = filtered
		d.mu.Unlock()
	}
	return filtered
}

func (d *Daemon) refreshLocations(ctx context.Context, force bool) ([]serverlist.Country, error) {
	d.locationsMu.Lock()
	defer d.locationsMu.Unlock()
	if !force {
		cached, savedAt, cacheErr := serverlist.LoadCache(d.paths.ServerList)
		age := time.Since(savedAt)
		if cacheErr == nil && age >= 0 && age < serverListFreshFor {
			if filtered := d.filterLocations(cached, d.knownFirefoxVersion()); len(filtered) > 0 {
				return filtered, nil
			}
		}
	}
	version := d.firefoxVersion(ctx)
	fetchCtx, cancel := context.WithTimeout(ctx, proxy.APIRequestTimeout)
	countries, err := serverlist.Fetch(fetchCtx)
	cancel()
	if err == nil && len(countries) > 0 {
		if saveErr := serverlist.SaveCache(d.paths.ServerList, countries); saveErr != nil {
			logx.Warn("saving server list failed path=%s err=%s", d.paths.ServerList, logx.Err(saveErr))
		}
		d.mu.Lock()
		d.serversAt = time.Now()
		d.mu.Unlock()
		return d.filterLocations(countries, version), nil
	}
	if err == nil {
		err = errors.New("server list is empty")
	}
	logx.Warn("fetching server list failed: %v", err)
	if cached, savedAt, cacheErr := serverlist.LoadCache(d.paths.ServerList); cacheErr == nil {
		logx.Info("using the server list saved %s", savedAt.Local().Format("2006-01-02 15:04"))
		if filtered := d.filterLocations(cached, d.knownFirefoxVersion()); len(filtered) > 0 {
			return filtered, err
		}
		return cached, err
	}
	d.mu.Lock()
	existing := append([]serverlist.Country(nil), d.countries...)
	d.mu.Unlock()
	if len(existing) > 0 {
		return existing, err
	}
	return nil, err
}

func (d *Daemon) serverListView() ServerListView {
	d.mu.Lock()
	countries := append([]serverlist.Country(nil), d.countries...)
	updated := d.serversAt
	cfg := d.cfg
	d.mu.Unlock()
	candidates := proxy.ConnectCandidates(countries)
	servers := make([]ServerView, 0, len(candidates))
	seen := make(map[string]bool, len(candidates))
	counts := make(map[string]*CountryView)
	for _, c := range candidates {
		key := strings.ToLower(c.Addr + "|" + c.CountryCode + "|" + c.CityCode + "|" + c.CityName)
		if seen[key] {
			continue
		}
		seen[key] = true
		recommended := c.IsRecommended()
		code := strings.ToUpper(strings.TrimSpace(c.CountryCode))
		name := strings.TrimSpace(c.CountryName)
		if recommended && code == "" {
			code = serverlist.RecommendedCountryCode
			name = "Recommended"
		}
		servers = append(servers, ServerView{
			Addr:        c.Addr,
			CountryName: name,
			CountryCode: code,
			CityName:    c.CityName,
			CityCode:    c.CityCode,
			Recommended: recommended,
		})
		if code != "" {
			entry := counts[code]
			if entry == nil {
				entry = &CountryView{Code: code, Name: name}
				counts[code] = entry
			}
			entry.Count++
		}
	}
	countryList := make([]CountryView, 0, len(counts))
	for _, entry := range counts {
		countryList = append(countryList, *entry)
	}
	sort.SliceStable(countryList, func(i, j int) bool {
		if countryList[i].Code == serverlist.RecommendedCountryCode {
			return true
		}
		if countryList[j].Code == serverlist.RecommendedCountryCode {
			return false
		}
		if countryList[i].Name != countryList[j].Name {
			return countryList[i].Name < countryList[j].Name
		}
		return countryList[i].Code < countryList[j].Code
	})
	selected := strings.TrimSpace(cfg.Proxy.Server)
	if e := d.currentEngine(); e != nil {
		e.mu.Lock()
		if e.selected.Addr != "" {
			selected = e.selected.Addr
		}
		e.mu.Unlock()
	}
	view := ServerListView{
		UpdatedAt: formatTime(updated),
		Countries: countryList,
		Servers:   servers,
		Selected:  selected,
	}
	return view
}
