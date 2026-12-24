package baseengine

import (
	"context"
	"net/netip"
	"sort"
	"time"
)

type youtubeSNIProxy struct {
	Resolver string
	IP       netip.Addr
}

var youtubeProxyCatalog = []dohEndpoint{
	{host: "wikimedia-dns.org", path: "/dns-query", ip: "185.71.138.138"},
	{host: "dnsforge.de", path: "/dns-query", ip: "49.12.67.122"},
	{host: "doh.libredns.gr", path: "/dns-query", ip: "116.202.176.26"},
	{host: "freedns.controld.com", path: "/p0", ip: "76.76.2.11"},
	{host: "dns.zapret.moe", path: "/dns-query", ip: "104.21.15.208"},
	{host: "dns.magicdns.ru", path: "/dns-query", ip: "109.120.187.249"},
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.14.14"},
	{host: "dns.comss.one", path: "/dns-query", ip: "91.107.124.176"},
}

func isGoogleOwnedIPV4(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	if !ip.Is4() {
		return false
	}
	b := ip.As4()
	prefixes := [][2]byte{
		{142, 250}, {142, 251}, {172, 217}, {216, 58}, {74, 125},
		{173, 194}, {108, 177}, {64, 233}, {209, 85}, {66, 249},
		{142, 252}, {192, 178}, {34, 64}, {34, 65},
	}
	for _, p := range prefixes {
		if b[0] == p[0] && b[1] == p[1] {
			return true
		}
	}
	return false
}

func selectYouTubeProxyIPs(raw map[string][][4]byte) []youtubeSNIProxy {
	seen := make(map[netip.Addr]bool)
	var out []youtubeSNIProxy
	for resolver, list := range raw {
		for _, b := range list {
			ip := netip.AddrFrom4(b)
			if !ip.IsValid() || ip.IsLoopback() || ip.IsPrivate() || ip.IsUnspecified() || ip.IsMulticast() {
				continue
			}
			if isGoogleOwnedIPV4(ip) || seen[ip] {
				continue
			}
			seen[ip] = true
			out = append(out, youtubeSNIProxy{Resolver: resolver, IP: ip})
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Resolver != out[j].Resolver {
			return out[i].Resolver < out[j].Resolver
		}
		return out[i].IP.Less(out[j].IP)
	})
	if len(out) > 6 {
		out = out[:6]
	}
	return out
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
	if n > 8 {
		n = 8
	}
	type result struct {
		resolver string
		ips      [][4]byte
	}
	results := make(chan result, n)
	for _, ep := range youtubeProxyCatalog[:n] {
		go func(target dohEndpoint) {
			resp, err := exchangeDoHWithPort(ctx, target, query, timeout, d.cfg.DoHPort)
			if err != nil || len(resp) < 12 {
				results <- result{resolver: target.host}
				return
			}
			results <- result{resolver: target.host, ips: extractIPv4Answers(resp)}
		}(ep)
	}
	raw := make(map[string][][4]byte)
	for i := 0; i < n; i++ {
		select {
		case res := <-results:
			raw[res.resolver] = append(raw[res.resolver], res.ips...)
		case <-ctx.Done():
			return selectYouTubeProxyIPs(raw)
		}
	}
	return selectYouTubeProxyIPs(raw)
}
