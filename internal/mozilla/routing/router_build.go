package routing

import (
	"errors"
	"fmt"
	"net/netip"
	"os"
	"path/filepath"
	"slices"
	"sort"
	"strings"
)

// New loads the geo lists the rules name and builds a router. A rule naming
// a tag that the file lacks is left out (MissingTags); a missing file is an
// error for Direct and Block, and leaves a Warp or Proxy rule out.
func New(cfg Config) (*Router, error) {
	siteTags, ipTags := map[string]bool{}, map[string]bool{}
	// The tags Direct and Block need, which must be there.
	siteNeeded, ipNeeded := false, false
	extTags := map[string]map[string]bool{} // file -> tags
	var parsed [4][]rule
	for i, list := range [][]string{cfg.Direct, cfg.Block, cfg.Warp, cfg.Proxy} {
		for _, text := range list {
			r, err := parseRule(text)
			if err != nil {
				return nil, err
			}
			parsed[i] = append(parsed[i], r)
			switch r.kind {
			case ruleGeoSite:
				siteTags[r.value] = true
				siteNeeded = siteNeeded || i < 2
			case ruleGeoIP:
				ipTags[r.value] = true
				ipNeeded = ipNeeded || i < 2
			case ruleExt:
				file, tag, _ := strings.Cut(r.value, ":")
				if extTags[file] == nil {
					extTags[file] = map[string]bool{}
				}
				extTags[file][tag] = true
			}
		}
	}
	var sites map[string]*DomainSet
	var geoips map[string]*IPSet
	var err error
	if len(siteTags) > 0 {
		sites, err = loadGeoSite(filepath.Join(cfg.Dir, GeoSiteFile), siteTags)
		if err != nil && (siteNeeded || !errors.Is(err, os.ErrNotExist)) {
			return nil, fmt.Errorf("reading %s: %w", GeoSiteFile, err)
		}
	}
	if len(ipTags) > 0 {
		geoips, err = loadGeoIP(filepath.Join(cfg.Dir, GeoIPFile), ipTags)
		if err != nil && (ipNeeded || !errors.Is(err, os.ErrNotExist)) {
			return nil, fmt.Errorf("reading %s: %w", GeoIPFile, err)
		}
	}
	// Other geosite files are optional: one not downloaded yet leaves its
	// rules out (named in Missing) rather than the whole routing.
	exts := map[string]map[string]*DomainSet{}
	var missing []string
	for file, tags := range extTags {
		sets, err := loadGeoSite(filepath.Join(cfg.Dir, file), tags)
		if errors.Is(err, os.ErrNotExist) {
			missing = append(missing, file)
			continue
		}
		if err != nil {
			return nil, fmt.Errorf("reading %s: %w", file, err)
		}
		exts[file] = sets
	}
	sort.Strings(missing)
	r := &Router{resolve: cfg.ResolveDomains, Missing: missing}
	// A rule whose tag is not there is left out.
	absent := func(name string) {
		if !slices.Contains(r.MissingTags, name) {
			r.MissingTags = append(r.MissingTags, name)
		}
	}
	var summary []string
	for i, rules := range parsed {
		var m matcher
		for _, rl := range rules {
			name := rl.kind + ":" + rl.value
			switch rl.kind {
			case ruleGeoSite:
				set := sites[rl.value]
				if set == nil {
					absent(name)
					continue
				}
				m.names, m.sets = append(m.names, name), append(m.sets, set)
				summary = append(summary, fmt.Sprintf("%s=%d", name, set.Len()))
			case ruleExt:
				file, tag, _ := strings.Cut(rl.value, ":")
				sets, loaded := exts[file]
				if !loaded {
					continue
				}
				set := sets[tag]
				if set == nil {
					absent(name)
					continue
				}
				m.names, m.sets = append(m.names, name), append(m.sets, set)
				summary = append(summary, fmt.Sprintf("%s=%d", name, set.Len()))
			case ruleGeoIP:
				set := geoips[rl.value]
				if set == nil {
					absent(name)
					continue
				}
				m.ipName, m.ips = append(m.ipName, name), append(m.ips, set)
				summary = append(summary, fmt.Sprintf("%s=%d", name, set.Len()))
			case ruleIP:
				set := &IPSet{}
				set.add(netip.MustParsePrefix(rl.value))
				set.finish()
				m.ipName, m.ips = append(m.ipName, rl.value), append(m.ips, set)
			default:
				set := newDomainSet()
				kinds := map[string]int{ruleDomain: domainSuffix, ruleFull: domainFull, ruleKeyword: domainPlain, ruleRegexp: domainRegex}
				if err := set.add(kinds[rl.kind], rl.value); err != nil {
					return nil, err
				}
				m.names, m.sets = append(m.names, name), append(m.sets, set)
			}
		}
		switch i {
		case 0:
			r.direct = m
		case 1:
			r.block = m
		case 2:
			r.warp = m
		default:
			r.proxy = m
		}
	}
	r.Summary = strings.Join(summary, " ")
	return r, nil
}
