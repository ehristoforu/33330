package turn

import (
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

func splitTarget(raw, transport string) (host, tr string, useTLS bool, err error) {
	tr = strings.ToLower(strings.TrimSpace(transport))
	u, perr := url.Parse(strings.TrimSpace(raw))
	hostPart := strings.TrimSpace(raw)
	scheme := ""
	if perr == nil && u != nil && u.Scheme != "" {
		scheme = strings.ToLower(u.Scheme)
		hostPart = u.Host
		if hostPart == "" {
			hostPart = u.Opaque
		}
		if hostPart == "" {
			hostPart = u.Path
		}
		if q := strings.ToLower(u.Query().Get("transport")); q != "" && tr == "" {
			tr = q
		}
	}
	if scheme == "turns" {
		useTLS = true
	}
	if tr == "" {
		tr = "udp"
	}
	if !strings.Contains(hostPart, ":") {
		if useTLS {
			hostPart += ":5349"
		} else {
			hostPart += ":3478"
		}
	}
	if _, _, serr := net.SplitHostPort(hostPart); serr != nil {
		return "", "", false, fmt.Errorf("turn: bad address %q", raw)
	}
	return hostPart, tr, useTLS, nil
}

func ParseURL(raw string) (scheme, host string, port int, transport string, err error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return "", "", 0, "", err
	}
	scheme = strings.ToLower(u.Scheme)
	host = u.Host
	if host == "" {
		host = u.Path
	}
	h, p, err := net.SplitHostPort(host)
	if err != nil {
		h = host
		p = "3478"
		if scheme == "turns" {
			p = "5349"
		}
	}
	port, _ = strconv.Atoi(p)
	transport = u.Query().Get("transport")
	if transport == "" {
		transport = "udp"
	}
	return scheme, h, port, transport, nil
}
