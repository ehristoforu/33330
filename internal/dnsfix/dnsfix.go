// Package dnsfix installs a DNS resolver that works in a standalone Go binary
// on Android, where /etc/resolv.conf may point at [::1]:53.
package dnsfix

import (
	"context"
	"fmt"
	"net"
	"strings"
	"time"
)

var publicDNS = []string{
	"1.1.1.1:53",
	"8.8.8.8:53",
	"77.88.8.8:53",
	"9.9.9.9:53",
}

// Install sets net.DefaultResolver to a resolver that tries the given servers
// first and then public resolvers. Servers may be host, host:port or IPv6.
func Install(servers []string) {
	list := normalize(servers)
	list = append(list, publicDNS...)
	seen := make(map[string]bool)
	var final []string
	for _, s := range list {
		if s == "" || seen[s] || isLoopback(s) {
			continue
		}
		seen[s] = true
		final = append(final, s)
	}
	if len(final) == 0 {
		final = publicDNS
	}
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			var last error
			for _, srv := range final {
				d := net.Dialer{Timeout: 3 * time.Second}
				c, err := d.DialContext(ctx, "udp", srv)
				if err == nil {
					return c, nil
				}
				last = err
			}
			if last == nil {
				last = fmt.Errorf("dns: no servers")
			}
			return nil, last
		},
	}
}

func normalize(in []string) []string {
	var out []string
	for _, s := range in {
		s = strings.TrimSpace(s)
		if s == "" {
			continue
		}
		if strings.HasPrefix(s, "[") {
			if strings.Contains(s, "]:") {
				out = append(out, s)
			} else {
				out = append(out, strings.Trim(s, "[]")+":53")
			}
			continue
		}
		if strings.Count(s, ":") > 1 {
			out = append(out, "["+s+"]:53")
		} else if strings.Contains(s, ":") {
			out = append(out, s)
		} else {
			out = append(out, s+":53")
		}
	}
	return out
}

func isLoopback(s string) bool {
	h := s
	if host, _, err := net.SplitHostPort(s); err == nil {
		h = host
	}
	h = strings.Trim(h, "[]")
	return h == "::1" || h == "127.0.0.1" || h == "localhost"
}
