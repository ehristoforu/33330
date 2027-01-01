package proxy

import (
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/serverlist"
)

func findProxyCandidate(proxyFlag string, countries []serverlist.Country) (Candidate, bool) {
	target, err := canonicalProxyAddr(proxyFlag)
	if err != nil {
		return Candidate{}, false
	}
	// One host can serve several records (e.g. the anycast host); the
	// first record in server-list order names it.
	for _, candidate := range ConnectCandidates(countries) {
		candidateAddr, err := canonicalProxyAddr(candidate.Addr)
		if err != nil {
			continue
		}
		if strings.EqualFold(candidateAddr, target) {
			return candidate, true
		}
	}
	return Candidate{}, false
}

func canonicalProxyAddr(raw string) (string, error) {
	proxyURL, err := NormalizeURL(raw)
	if err != nil {
		return "", err
	}
	host := proxyURL.Host
	if proxyURL.Port() == "" {
		host = net.JoinHostPort(proxyURL.Hostname(), "443")
	}
	return strings.ToLower(host), nil
}

func connectProxyHosts(countries []serverlist.Country) []string {
	candidates := ConnectCandidates(countries)
	proxies := make([]string, 0, len(candidates))
	for _, candidate := range candidates {
		proxies = append(proxies, candidate.Addr)
	}
	return proxies
}

func ConnectCandidates(countries []serverlist.Country) []Candidate {
	var proxies []Candidate
	for _, country := range countries {
		for _, city := range country.Cities {
			for _, srv := range city.Servers {
				if srv.Quarantined {
					continue
				}
				// Firefox defaults a missing server port to 443 and a
				// missing protocol list to CONNECT on the server itself.
				serverPort := srv.Port
				if serverPort <= 0 {
					serverPort = serverlist.DefaultServerPort
				}
				candidate := func(host string, port int) Candidate {
					return Candidate{
						Addr:        net.JoinHostPort(host, strconv.Itoa(port)),
						CountryName: country.Name,
						CountryCode: country.Code,
						CityName:    city.Name,
						CityCode:    city.Code,
					}
				}
				if len(srv.Protocols) == 0 {
					if srv.Hostname != "" {
						proxies = append(proxies, candidate(srv.Hostname, serverPort))
					}
					continue
				}
				for _, proto := range srv.Protocols {
					if proto.Name != "connect" {
						continue
					}
					if scheme := strings.TrimSpace(proto.Scheme); scheme != "" && !strings.EqualFold(scheme, "https") {
						// Only TLS (https) CONNECT upstreams are supported.
						continue
					}
					host, port := proto.Host, proto.Port
					if host == "" {
						host = srv.Hostname
					}
					if port <= 0 {
						port = serverPort
					}
					if host != "" {
						proxies = append(proxies, candidate(host, port))
					}
				}
			}
		}
	}
	return proxies
}

func NormalizeURL(raw string) (*url.URL, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil, fmt.Errorf("empty proxy value")
	}
	if !strings.Contains(raw, "://") {
		raw = "https://" + raw
	}
	parsed, err := url.Parse(raw)
	if err != nil {
		return nil, err
	}
	if parsed.Host == "" {
		return nil, fmt.Errorf("missing proxy host")
	}
	return parsed, nil
}
