package baseengine

import (
	"context"
	"net"
	"net/netip"
	"sort"
	"sync"
	"time"
)

type youtubeSNIProxy struct {
	Resolver string
	IP       netip.Addr
}

type youtubeProxySource struct {
	host      string
	path      string
	dohPort   int
	dotPort   int
	bootstrap []string
}

var youtubeProxyCatalog = []youtubeProxySource{
	{host: "tamaev-gifts.xyz", path: "/dns-query", dohPort: 443, dotPort: 853},
	{host: "dns.wlrus.cfd", path: "/dns-query", dohPort: 443, dotPort: 853, bootstrap: []string{"138.124.254.134", "95.85.240.254"}},
	{host: "dns.comss.one", path: "/dns-query", dohPort: 443, dotPort: 853, bootstrap: []string{"91.107.124.176", "45.8.146.110", "45.8.146.108"}},
}

func isGoogleOwnedIPV4(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	if !ip.Is4() {
		return false
	}
	o := ip.As4()
	return (o[0] == 142 && (o[1] == 250 || o[1] == 251)) ||
		(o[0] == 172 && o[1] == 217) ||
		(o[0] == 216 && o[1] == 58 && o[2] >= 192 && o[2] <= 223) ||
		(o[0] == 64 && o[1] == 233 && o[2] >= 160 && o[2] <= 191) ||
		(o[0] == 74 && o[1] == 125) ||
		(o[0] == 173 && o[1] == 194) ||
		(o[0] == 209 && o[1] == 85 && o[2] >= 128) ||
		(o[0] == 108 && o[1] == 177 && o[2] < 128) ||
		(o[0] == 192 && (o[1] == 178 || o[1] == 179)) ||
		(o[0] == 216 && o[1] == 239 && o[2] >= 32 && o[2] <= 63)
}

func selectYouTubeProxyIPs(raw map[string][][4]byte) []youtubeSNIProxy {
	resolvers := make([]string, 0, len(raw))
	for resolver := range raw {
		resolvers = append(resolvers, resolver)
	}
	sort.Strings(resolvers)
	seen := make(map[netip.Addr]bool)
	perResolver := make(map[string][]netip.Addr, len(resolvers))
	for _, resolver := range resolvers {
		var clean []netip.Addr
		for _, b := range raw[resolver] {
			ip := netip.AddrFrom4(b)
			if !isUsablePublicIPv4(ip) || isGoogleOwnedIPV4(ip) || seen[ip] {
				continue
			}
			seen[ip] = true
			clean = append(clean, ip)
			if len(clean) >= 3 {
				break
			}
		}
		perResolver[resolver] = clean
	}
	var out []youtubeSNIProxy
	for round := 0; len(out) < 6; round++ {
		added := false
		for _, resolver := range resolvers {
			list := perResolver[resolver]
			if round < len(list) {
				out = append(out, youtubeSNIProxy{Resolver: resolver, IP: list[round]})
				added = true
				if len(out) >= 6 {
					break
				}
			}
		}
		if !added {
			break
		}
	}
	return out
}

func (d *dnsResolver) resolveDiscoveryHost(ctx context.Context, host string, bootstrap []string) []string {
	if len(bootstrap) > 0 {
		return bootstrap
	}
	query := buildDNSQueryWire(host)
	if len(query) > 0 {
		if resp, err := d.raceDoH(ctx, query, dohGeneralPool, 1100*time.Millisecond); err == nil {
			var ips []string
			for _, b := range extractIPv4Answers(resp) {
				ip := netip.AddrFrom4(b)
				if isUsablePublicIPv4(ip) {
					ips = append(ips, ip.String())
				}
			}
			if len(ips) > 0 {
				return ips
			}
		}
	}
	lookupCtx, cancel := context.WithTimeout(ctx, 900*time.Millisecond)
	defer cancel()
	addrs, err := net.DefaultResolver.LookupNetIP(lookupCtx, "ip4", host)
	if err != nil {
		return nil
	}
	seen := make(map[string]bool)
	var ips []string
	for _, addr := range addrs {
		ip := addr.Unmap()
		if isUsablePublicIPv4(ip) && !seen[ip.String()] {
			seen[ip.String()] = true
			ips = append(ips, ip.String())
		}
	}
	return ips
}

func (d *dnsResolver) queryYouTubeProxySource(ctx context.Context, src youtubeProxySource, query []byte) [][4]byte {
	hostIPs := d.resolveDiscoveryHost(ctx, src.host, src.bootstrap)
	if len(hostIPs) == 0 {
		return nil
	}
	results := make(chan [][4]byte, len(hostIPs))
	var wg sync.WaitGroup
	for _, ip := range hostIPs {
		wg.Add(1)
		go func(addr string) {
			defer wg.Done()
			ep := dohEndpoint{host: src.host, path: src.path, ip: addr, port: src.dohPort}
			reqCtx, cancel := context.WithTimeout(ctx, 1200*time.Millisecond)
			defer cancel()
			resp, err := exchangeDoHWithPort(reqCtx, ep, query, 1200*time.Millisecond, 0)
			if err != nil || len(resp) < 12 {
				return
			}
			if answers := extractIPv4Answers(resp); len(answers) > 0 {
				results <- answers
			}
		}(ip)
	}
	go func() {
		wg.Wait()
		close(results)
	}()
	for answers := range results {
		if len(answers) > 0 {
			return answers
		}
	}
	if ctx.Err() != nil {
		return nil
	}
	dotResults := make(chan [][4]byte, len(hostIPs))
	var dotWG sync.WaitGroup
	for _, ip := range hostIPs {
		dotWG.Add(1)
		go func(addr string) {
			defer dotWG.Done()
			ep := dotEndpoint{host: src.host, ip: addr, port: src.dotPort}
			reqCtx, cancel := context.WithTimeout(ctx, 900*time.Millisecond)
			defer cancel()
			resp, err := exchangeDoTWithPort(reqCtx, ep, query, 900*time.Millisecond, 0)
			if err != nil || len(resp) < 12 {
				return
			}
			if answers := extractIPv4Answers(resp); len(answers) > 0 {
				dotResults <- answers
			}
		}(ip)
	}
	go func() {
		dotWG.Wait()
		close(dotResults)
	}()
	for answers := range dotResults {
		if len(answers) > 0 {
			return answers
		}
	}
	return nil
}

func (d *dnsResolver) discoverYouTubeSNIProxies(parent context.Context, timeout time.Duration) []youtubeSNIProxy {
	if timeout <= 0 {
		timeout = 2800 * time.Millisecond
	}
	query := buildDNSQueryWire("www.youtube.com")
	if len(query) == 0 || d.e == nil {
		return nil
	}
	ctx, cancel := context.WithTimeout(parent, timeout)
	defer cancel()
	n := len(youtubeProxyCatalog)
	type result struct {
		resolver string
		ips      [][4]byte
	}
	results := make(chan result, n)
	for _, src := range youtubeProxyCatalog[:n] {
		go func(target youtubeProxySource) {
			results <- result{resolver: target.host, ips: d.queryYouTubeProxySource(ctx, target, query)}
		}(src)
	}
	raw := make(map[string][][4]byte, n)
	for i := 0; i < n; i++ {
		select {
		case res := <-results:
			if len(res.ips) > 0 {
				raw[res.resolver] = append(raw[res.resolver], res.ips...)
			}
		case <-ctx.Done():
			return selectYouTubeProxyIPs(raw)
		}
	}
	return selectYouTubeProxyIPs(raw)
}
