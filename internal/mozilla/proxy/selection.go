package proxy

import (
	"errors"
	"fmt"
	"math/rand/v2"
	"os"
	"slices"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
)

type Candidate struct {
	Addr        string
	CountryName string
	CountryCode string
	CityName    string
	CityCode    string
}

// IsRecommended reports whether the candidate belongs to the recommended
// (anycast) location rather than a specific country.
func (p Candidate) IsRecommended() bool {
	return strings.EqualFold(strings.TrimSpace(p.CountryCode), serverlist.RecommendedCountryCode)
}

type proxySelectionState struct {
	Addr        string `json:"addr"`
	CountryName string `json:"country_name,omitempty"`
	CountryCode string `json:"country_code,omitempty"`
	CityName    string `json:"city_name,omitempty"`
	CityCode    string `json:"city_code,omitempty"`
}

func (p Candidate) CountryNameOrUnknown() string {
	if p.CountryName == "" {
		return "unknown"
	}
	return p.CountryName
}

func (p Candidate) CountryCodeOrUnknown() string {
	if p.CountryCode == "" {
		return "unknown"
	}
	return p.CountryCode
}

func (p Candidate) CityNameOrUnknown() string {
	if p.CityName == "" {
		return "unknown"
	}
	return p.CityName
}

func (p Candidate) CityCodeOrUnknown() string {
	if p.CityCode == "" {
		return "unknown"
	}
	return p.CityCode
}

func resolveProxy(proxyFlag string, countries []serverlist.Country) (Candidate, error) {
	candidate, _, err := ResolveWithStateAndCountry(proxyFlag, "", countries, "", nil)
	return candidate, err
}

func resolveProxyWithState(proxyFlag string, countries []serverlist.Country, stateFile string) (Candidate, bool, error) {
	return ResolveWithStateAndCountry(proxyFlag, "", countries, stateFile, nil)
}

// ResolveWithStateAndCountry selects the upstream: proxyFlag when set,
// else the persisted choice in stateFile when it suits countryFilter and is
// still a list entry, else a server of the location (selectProxyCandidate).
// avoided (nil: none) reports servers that failed recently
// (ServerFailover.Avoided): a persisted one is replaced, and selection
// skips them while the location has another.
func ResolveWithStateAndCountry(proxyFlag, countryFilter string, countries []serverlist.Country, stateFile string, avoided func(addr string) bool) (Candidate, bool, error) {
	if proxyFlag != "" {
		if matched, ok := findProxyCandidate(proxyFlag, countries); ok {
			matched.Addr = proxyFlag
			return matched, false, nil
		}
		return Candidate{Addr: proxyFlag}, false, nil
	}

	if stateFile != "" {
		persisted, err := loadProxySelection(stateFile)
		if err == nil {
			if avoided != nil && avoided(persisted.Addr) && len(countries) > 0 {
				logx.Info("persisted proxy failed recently; selecting another server of the location proxy=%s", persisted.Addr)
			} else if proxyCandidateMatchesCountry(persisted, countryFilter) {
				if matched, ok := findProxyCandidate(persisted.Addr, countries); ok {
					matched.Addr = persisted.Addr
					return matched, true, nil
				}
				if len(countries) == 0 {
					return persisted, true, nil
				}
				logx.Warn("persisted proxy is no longer a server-list entry; selecting a replacement proxy=%s", persisted.Addr)
			} else if countryFilter != "" {
				logx.Info("persisted proxy does not match configured country; selecting a replacement proxy=%s persisted_country_code=%s configured_country=%q",
					persisted.Addr,
					persisted.CountryCodeOrUnknown(),
					countryFilter,
				)
			}
		} else if !errors.Is(err, os.ErrNotExist) {
			logx.Warn("loading persisted proxy selection failed path=%s err=%s", stateFile, logx.Err(err))
		}
	}

	candidate, err := selectProxyCandidate(countries, countryFilter, avoided)
	if err != nil {
		return Candidate{}, false, err
	}
	return candidate, false, nil
}

// selectProxyCandidate picks a server of the location countryFilter
// selects (locationMatcher) in its first city, skipping the servers
// avoided reports (nil: none) unless the location has no other.
func selectProxyCandidate(countries []serverlist.Country, countryFilter string, avoided func(addr string) bool) (Candidate, error) {
	proxies := ConnectCandidates(countries)
	if len(proxies) == 0 {
		return Candidate{}, fmt.Errorf("no CONNECT proxies available from server list or persisted state; pass -country CODE or -proxy HOST:PORT")
	}
	match, err := locationMatcher(proxies, countryFilter)
	if err != nil {
		return Candidate{}, err
	}
	if avoided != nil {
		if candidate, ok := pickInFirstCity(proxies, func(c Candidate) bool { return match(c) && !avoided(c.Addr) }); ok {
			return candidate, nil
		}
	}
	if candidate, ok := pickInFirstCity(proxies, match); ok {
		return candidate, nil
	}
	return Candidate{}, fmt.Errorf("no CONNECT proxy found for country %q; available country codes: %s", strings.TrimSpace(countryFilter), availableCountryCodes(proxies))
}

// locationMatcher returns what selects the servers of the location for
// countryFilter: the country's (or the recommended location's for REC and
// "recommended"); without a filter the recommended location's, as in
// Firefox, or every server when the list has a single country and no
// recommended location. Every location is offered, including those the
// server list marks locked: Guardian servers accept an ordinary
// account's pass on them.
func locationMatcher(proxies []Candidate, countryFilter string) (func(Candidate) bool, error) {
	countryFilter = strings.TrimSpace(countryFilter)
	if countryFilter != "" {
		return func(c Candidate) bool { return proxyCandidateMatchesCountry(c, countryFilter) }, nil
	}
	if slices.ContainsFunc(proxies, Candidate.IsRecommended) {
		return Candidate.IsRecommended, nil
	}
	selectedCountryCode := ""
	for _, candidate := range proxies {
		code := strings.ToUpper(strings.TrimSpace(candidate.CountryCode))
		if code == "" {
			continue
		}
		if selectedCountryCode == "" {
			selectedCountryCode = code
			continue
		}
		if code != selectedCountryCode {
			return nil, fmt.Errorf("multiple VPN countries are available; pass -country CODE or -proxy HOST:PORT instead of selecting a random country (available: %s)", availableCountryCodes(proxies))
		}
	}
	return func(Candidate) bool { return true }, nil
}

// LocationCandidates lists, in server-list order, the servers of the
// location countryFilter selects (locationMatcher): the servers that
// ServerFailover moves the upstream among. It is empty when the filter
// selects nothing.
func LocationCandidates(countries []serverlist.Country, countryFilter string) []Candidate {
	proxies := ConnectCandidates(countries)
	match, err := locationMatcher(proxies, countryFilter)
	if err != nil {
		return nil
	}
	var location []Candidate
	for _, c := range proxies {
		if match(c) {
			location = append(location, c)
		}
	}
	return location
}

// pickInFirstCity picks, as Firefox's server list does, the first city
// among the candidates that match and one of its servers at random, so
// the users of a location spread over its servers. ok is false when none
// matches.
func pickInFirstCity(candidates []Candidate, match func(Candidate) bool) (pick Candidate, ok bool) {
	var city []Candidate
	for _, c := range candidates {
		if !match(c) {
			continue
		}
		if len(city) > 0 && (c.CountryCode != city[0].CountryCode || c.CityCode != city[0].CityCode || c.CityName != city[0].CityName) {
			continue
		}
		city = append(city, c)
	}
	if len(city) == 0 {
		return Candidate{}, false
	}
	return city[rand.IntN(len(city))], true
}

func proxyCandidateMatchesCountry(candidate Candidate, countryFilter string) bool {
	countryFilter = strings.TrimSpace(countryFilter)
	if countryFilter == "" {
		return true
	}
	if strings.EqualFold(countryFilter, "recommended") {
		return candidate.IsRecommended()
	}
	return strings.EqualFold(strings.TrimSpace(candidate.CountryCode), countryFilter) ||
		strings.EqualFold(strings.TrimSpace(candidate.CountryName), countryFilter)
}

func availableCountryCodes(candidates []Candidate) string {
	seen := make(map[string]struct{})
	codes := make([]string, 0)
	for _, candidate := range candidates {
		code := strings.ToUpper(strings.TrimSpace(candidate.CountryCode))
		if code == "" {
			continue
		}
		if _, ok := seen[code]; ok {
			continue
		}
		seen[code] = struct{}{}
		codes = append(codes, code)
	}
	if len(codes) == 0 {
		return "unknown"
	}
	return strings.Join(codes, ",")
}
