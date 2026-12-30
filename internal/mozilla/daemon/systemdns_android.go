//go:build android

package daemon

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"sync/atomic"
	"time"
)

var systemDNSServers atomic.Pointer[[]string]

var systemDNSTurn atomic.Uint64

func init() {
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial:     dialSystemDNS,
	}
}

func setSystemDNS(servers []string) {
	normalized := make([]string, 0, len(servers))
	seen := make(map[string]bool, len(servers))
	for _, raw := range servers {
		addr, err := netip.ParseAddr(raw)
		if err != nil {
			host, port, splitErr := net.SplitHostPort(raw)
			if splitErr != nil {
				continue
			}
			addr, err = netip.ParseAddr(host)
			if err != nil {
				continue
			}
			if port != "53" {
				key := net.JoinHostPort(addr.WithZone("").String(), port)
				if !seen[key] {
					seen[key] = true
					normalized = append(normalized, key)
				}
				continue
			}
		}
		key := net.JoinHostPort(addr.WithZone("").String(), "53")
		if !seen[key] {
			seen[key] = true
			normalized = append(normalized, key)
		}
	}
	if len(normalized) == 0 {
		return
	}
	systemDNSServers.Store(&normalized)
}

func dialSystemDNS(ctx context.Context, network, _ string) (net.Conn, error) {
	list := systemDNSServers.Load()
	if list == nil || len(*list) == 0 {
		return nil, errors.New("system DNS is not configured")
	}
	servers := *list
	server := servers[int(systemDNSTurn.Add(1))%len(servers)]
	dialer := net.Dialer{Timeout: 4 * time.Second}
	return dialer.DialContext(ctx, network, server)
}
