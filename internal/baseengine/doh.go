package baseengine

import (
	"net"
	"net/url"
	"strconv"
	"strings"
	"time"
)

type dohEndpoint struct {
	host string
	path string
	ip   string
	port int
}

func customDoHEndpoint(cfg *Config) (dohEndpoint, bool) {
	if cfg == nil {
		return dohEndpoint{}, false
	}
	raw := strings.TrimSpace(cfg.DoHURL)
	ip := strings.TrimSpace(cfg.DoHIP)
	if raw == "" || ip == "" || net.ParseIP(ip) == nil {
		return dohEndpoint{}, false
	}
	u, err := url.Parse(raw)
	if err != nil || !strings.EqualFold(u.Scheme, "https") || u.Hostname() == "" {
		return dohEndpoint{}, false
	}
	path := u.RequestURI()
	if path == "" || path == "/" {
		path = "/dns-query"
	}
	ep := dohEndpoint{host: u.Hostname(), path: path, ip: ip}
	if port := u.Port(); port != "" {
		if v, err := strconv.Atoi(port); err == nil && v > 0 && v < 65536 {
			ep.port = v
		}
	}
	return ep, true
}

func dohEndpointAddr(ep dohEndpoint, overridePort int) string {
	port := overridePort
	if port <= 0 {
		port = ep.port
	}
	if port <= 0 {
		port = 443
	}
	return net.JoinHostPort(ep.ip, strconv.Itoa(port))
}

var dohYoutubeCleanEU = []dohEndpoint{
	{host: "wikimedia-dns.org", path: "/dns-query", ip: "185.71.138.138"},
	{host: "dnsforge.de", path: "/dns-query", ip: "49.12.67.122"},
	{host: "doh.libredns.gr", path: "/dns-query", ip: "116.202.176.26"},
	{host: "freedns.controld.com", path: "/p0", ip: "76.76.2.11"},
	{host: "dns.zapret.moe", path: "/dns-query", ip: "104.21.15.208"},
	{host: "dns.magicdns.ru", path: "/dns-query", ip: "109.120.187.249"},
	{host: "dnsforge.de", path: "/dns-query", ip: "91.99.154.175"},
	{host: "dns.zapret.moe", path: "/dns-query", ip: "172.67.164.60"},
}

var dohGeneralPool = []dohEndpoint{
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.14.14"},
	{host: "common.dot.dns.yandex.net", path: "/dns-query", ip: "77.88.8.8"},
	{host: "dns.comss.one", path: "/dns-query", ip: "91.107.124.176"},
	{host: "cloudflare-dns.com", path: "/dns-query", ip: "188.114.96.1"},
	{host: "dns.quad9.net", path: "/dns-query", ip: "9.9.9.9"},
	{host: "dns.google", path: "/dns-query", ip: "8.8.8.8"},
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.15.15"},
	{host: "common.dot.dns.yandex.net", path: "/dns-query", ip: "77.88.8.1"},
	{host: "dns.comss.one", path: "/dns-query", ip: "45.8.146.110"},
	{host: "dns.comss.one", path: "/dns-query", ip: "45.8.146.108"},
	{host: "cloudflare-dns.com", path: "/dns-query", ip: "1.1.1.1"},
	{host: "cloudflare-dns.com", path: "/dns-query", ip: "1.0.0.1"},
	{host: "dns11.quad9.net", path: "/dns-query", ip: "149.112.112.112"},
	{host: "dns.google", path: "/dns-query", ip: "8.8.4.4"},
}

var dohRuPool = []dohEndpoint{
	{host: "common.dot.dns.yandex.net", path: "/dns-query", ip: "77.88.8.8"},
	{host: "dns.comss.one", path: "/dns-query", ip: "91.107.124.176"},
	{host: "common.dot.dns.yandex.net", path: "/dns-query", ip: "77.88.8.1"},
	{host: "dns.comss.one", path: "/dns-query", ip: "45.8.146.110"},
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.14.14"},
	{host: "cloudflare-dns.com", path: "/dns-query", ip: "1.1.1.1"},
	{host: "dns.comss.one", path: "/dns-query", ip: "45.8.146.108"},
}

var dohYouTubeAltPool = []dohEndpoint{
	{host: "dns.google", path: "/dns-query", ip: "8.8.8.8"},
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.14.14"},
	{host: "cloudflare-dns.com", path: "/dns-query", ip: "1.1.1.1"},
	{host: "dns.comss.one", path: "/dns-query", ip: "91.107.124.176"},
	{host: "dns.google", path: "/dns-query", ip: "8.8.4.4"},
	{host: "dns.adguard-dns.com", path: "/dns-query", ip: "94.140.15.15"},
}

const dohRaceCount = 4
const dohStagger = 120 * time.Millisecond
const dohPenaltyWindow = 60 * time.Second

func (d *dnsResolver) isDoHPenalized(ep dohEndpoint) bool {
	key := ep.host + "@" + ep.ip
	d.dohMu.Lock()
	defer d.dohMu.Unlock()
	until, ok := d.dohDead[key]
	if !ok {
		return false
	}
	if time.Now().After(until) {
		delete(d.dohDead, key)
		return false
	}
	return true
}

func (d *dnsResolver) penalizeDoH(ep dohEndpoint) {
	key := ep.host + "@" + ep.ip
	d.dohMu.Lock()
	if len(d.dohDead) > 128 {
		now := time.Now()
		for k, until := range d.dohDead {
			if now.After(until) {
				delete(d.dohDead, k)
			}
		}
	}
	d.dohDead[key] = time.Now().Add(dohPenaltyWindow)
	d.dohMu.Unlock()
}

func (d *dnsResolver) clearDoHPenalty(ep dohEndpoint) {
	key := ep.host + "@" + ep.ip
	d.dohMu.Lock()
	delete(d.dohDead, key)
	d.dohMu.Unlock()
}

func (d *dnsResolver) orderedDoH(pool []dohEndpoint) []dohEndpoint {
	healthy := make([]dohEndpoint, 0, len(pool))
	dead := make([]dohEndpoint, 0, len(pool))
	for _, ep := range pool {
		if d.isDoHPenalized(ep) {
			dead = append(dead, ep)
		} else {
			healthy = append(healthy, ep)
		}
	}
	return append(healthy, dead...)
}
