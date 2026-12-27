package baseengine

import (
	"bufio"
	"bytes"
	"context"
	"crypto/tls"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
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

func (d *dnsResolver) raceDoH(parent context.Context, query []byte, pool []dohEndpoint, timeout time.Duration) ([]byte, error) {
	if timeout <= 0 {
		timeout = 2200 * time.Millisecond
	}
	ordered := d.orderedDoH(pool)
	if len(ordered) == 0 {
		return nil, errors.New("doh: empty pool")
	}
	var lastErr error
	for start := 0; start < len(ordered); start += dohRaceCount {
		end := start + dohRaceCount
		if end > len(ordered) {
			end = len(ordered)
		}
		batch := ordered[start:end]
		ctx, cancel := context.WithCancel(parent)
		type outcome struct {
			ep   dohEndpoint
			resp []byte
			err  error
		}
		results := make(chan outcome, len(batch))
		var wg sync.WaitGroup
		for i, ep := range batch {
			wg.Add(1)
			go func(idx int, target dohEndpoint) {
				defer wg.Done()
				if idx > 0 {
					delay := time.Duration(idx) * dohStagger
					timer := time.NewTimer(delay)
					select {
					case <-timer.C:
					case <-ctx.Done():
						timer.Stop()
						return
					}
				}
				resp, err := exchangeDoHWithPort(ctx, target, query, timeout, d.cfg.DoHPort)
				results <- outcome{ep: target, resp: resp, err: err}
			}(i, ep)
		}
		go func() {
			wg.Wait()
			close(results)
		}()
		winner := false
		for res := range results {
			if res.err == nil && res.resp != nil {
				d.clearDoHPenalty(res.ep)
				cancel()
				return res.resp, nil
			}
			d.penalizeDoH(res.ep)
			if res.err != nil {
				lastErr = res.err
			} else {
				lastErr = errors.New("doh: bad response")
			}
			if !winner && ctx.Err() != nil {
				break
			}
		}
		cancel()
		if lastErr == nil {
			lastErr = errors.New("doh: no valid response")
		}
	}
	return nil, lastErr
}

func exchangeDoH(parent context.Context, ep dohEndpoint, query []byte, timeout time.Duration) ([]byte, error) {
	return exchangeDoHWithPort(parent, ep, query, timeout, 0)
}

func exchangeDoHWithPort(parent context.Context, ep dohEndpoint, query []byte, timeout time.Duration, overridePort int) ([]byte, error) {
	return exchangeDoHTLS(parent, ep, query, timeout, overridePort, nil)
}

func exchangeDoHTLS(parent context.Context, ep dohEndpoint, query []byte, timeout time.Duration, overridePort int, baseTLS *tls.Config) ([]byte, error) {
	ctx, cancel := context.WithTimeout(parent, timeout)
	defer cancel()
	dialer := net.Dialer{Timeout: timeout}
	addr := dohEndpointAddr(ep, overridePort)
	raw, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return nil, err
	}
	tlsCfg := &tls.Config{
		ServerName: ep.host,
		MinVersion: tls.VersionTLS12,
		NextProtos: []string{"http/1.1"},
	}
	if baseTLS != nil {
		cp := baseTLS.Clone()
		if cp.ServerName == "" {
			cp.ServerName = ep.host
		}
		cp.NextProtos = []string{"http/1.1"}
		tlsCfg = cp
	}
	conn := tls.Client(raw, tlsCfg)
	stopWatch := make(chan struct{})
	defer close(stopWatch)
	go func() {
		select {
		case <-ctx.Done():
			_ = raw.Close()
		case <-stopWatch:
		}
	}()
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if err := conn.HandshakeContext(ctx); err != nil {
		return nil, err
	}
	port := overridePort
	if port <= 0 {
		port = ep.port
	}
	urlHost := ep.host
	if port > 0 && port != 443 {
		urlHost = net.JoinHostPort(ep.host, strconv.Itoa(port))
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, "https://"+urlHost+ep.path, bytes.NewReader(query))
	if err != nil {
		return nil, err
	}
	req.Host = ep.host
	req.Header.Set("Accept", "application/dns-message")
	req.Header.Set("Content-Type", "application/dns-message")
	req.Header.Set("User-Agent", "FrameCraft/Base")
	req.Close = true
	req.ContentLength = int64(len(query))
	if err := req.Write(conn); err != nil {
		return nil, err
	}
	resp, err := http.ReadResponse(bufio.NewReader(conn), req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, errors.New("doh: http " + strconv.Itoa(resp.StatusCode))
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 65536))
	if err != nil {
		return nil, err
	}
	if len(body) < 12 || body[2]&0x80 == 0 {
		return nil, errors.New("doh: invalid dns wire")
	}
	if len(query) >= 2 && (body[0] != query[0] || body[1] != query[1]) {
		return nil, errors.New("doh: txid mismatch")
	}
	rcode := body[3] & 0x0F
	if rcode == 1 || rcode == 2 || rcode == 5 {
		return nil, errors.New("doh: dns rcode " + strconv.Itoa(int(rcode)))
	}
	return body, nil
}
