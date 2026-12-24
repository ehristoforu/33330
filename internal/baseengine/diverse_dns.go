package baseengine

import (
	"context"
	"net/netip"
	"time"
)

func isRUThrottledAddr(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	ip = ip.Unmap()
	if !ip.Is4() {
		return false
	}
	return isRUThrottledGFE(ip.As4())
}

func ipv4AddrsFromResp(resp []byte) []netip.Addr {
	if len(resp) < 12 {
		return nil
	}
	var out []netip.Addr
	for _, raw := range extractIPv4Answers(resp) {
		ip := netip.AddrFrom4(raw)
		if !ip.IsValid() || ip.IsLoopback() || ip.IsPrivate() || ip.IsUnspecified() || ip.IsMulticast() {
			continue
		}
		out = append(out, ip)
	}
	return out
}

func allAddrsThrottled(ips []netip.Addr) bool {
	if len(ips) == 0 {
		return false
	}
	for _, ip := range ips {
		if !isRUThrottledAddr(ip) {
			return false
		}
	}
	return true
}

func mergeDiverseIPv4(base, extra []netip.Addr) []netip.Addr {
	seen := make(map[netip.Addr]bool, len(base)+len(extra))
	clean := make([]netip.Addr, 0, len(base)+len(extra))
	throttled := make([]netip.Addr, 0, 4)
	add := func(ip netip.Addr) {
		if !ip.IsValid() {
			return
		}
		ip = ip.Unmap()
		if !ip.Is4() || ip.IsLoopback() || ip.IsPrivate() || ip.IsUnspecified() || ip.IsMulticast() {
			return
		}
		if seen[ip] {
			return
		}
		seen[ip] = true
		if isRUThrottledAddr(ip) {
			throttled = append(throttled, ip)
		} else {
			clean = append(clean, ip)
		}
	}
	for _, ip := range base {
		add(ip)
	}
	for _, ip := range extra {
		add(ip)
	}
	return append(clean, throttled...)
}

func (d *dnsResolver) resolveDiverseIPv4(host string) []netip.Addr {
	query := buildDNSQueryWire(host)
	if len(query) == 0 || d.e == nil {
		return nil
	}
	d.e.stats.diverseDNS()
	ctx, cancel := context.WithTimeout(d.e.ctx, 850*time.Millisecond)
	defer cancel()
	pools := [][]dohEndpoint{dohYoutubeCleanEU, dohGeneralPool}
	results := make(chan []netip.Addr, len(pools))
	for _, pool := range pools {
		go func(p []dohEndpoint) {
			resp, err := d.raceDoH(ctx, query, p, 750*time.Millisecond)
			if err != nil || len(resp) < 12 {
				results <- nil
				return
			}
			results <- ipv4AddrsFromResp(resp)
		}(pool)
	}
	var out []netip.Addr
	for i := 0; i < len(pools); i++ {
		select {
		case ips := <-results:
			out = append(out, ips...)
		case <-ctx.Done():
			return out
		}
	}
	return out
}
