package baseengine

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"
)

type dnsCacheEntry struct {
	resp    []byte
	expires time.Time
}

type dnsResolver struct {
	cfg       *Config
	e         *Engine
	upstreams []string
	mu        sync.Mutex
	cache     map[string]dnsCacheEntry
}

var publicDNS = []string{"1.1.1.1:53", "8.8.8.8:53", "77.88.8.8:53", "9.9.9.9:53"}

func newDNSResolver(cfg *Config, e *Engine) *dnsResolver {
	var list []string
	seen := make(map[string]bool)
	add := func(s string) {
		s = normalizeDNSServer(s)
		if s == "" || seen[s] || isLoopbackDNS(s) || strings.HasPrefix(s, "198.18.") {
			return
		}
		seen[s] = true
		list = append(list, s)
	}
	for _, s := range cfg.DNSServers {
		add(s)
	}
	for _, s := range publicDNS {
		add(s)
	}
	if len(list) == 0 {
		list = append(list, publicDNS...)
	}
	return &dnsResolver{
		cfg:       cfg,
		e:         e,
		upstreams: list,
		cache:     make(map[string]dnsCacheEntry),
	}
}

func normalizeDNSServer(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	if strings.HasPrefix(s, "[") {
		if strings.Contains(s, "]:") {
			return s
		}
		return strings.Trim(s, "[]") + ":53"
	}
	if strings.Count(s, ":") > 1 {
		return "[" + s + "]:53"
	}
	if !strings.Contains(s, ":") {
		return s + ":53"
	}
	return s
}

func isLoopbackDNS(s string) bool {
	host, _, err := net.SplitHostPort(s)
	if err != nil {
		host = strings.Trim(s, "[]")
	}
	host = strings.Trim(host, "[]")
	return host == "127.0.0.1" || host == "::1" || strings.EqualFold(host, "localhost")
}

func (d *dnsResolver) cacheKey(query []byte) string {
	if len(query) <= 2 {
		return ""
	}
	return string(query[2:])
}

func (d *dnsResolver) handleQuery(src netip.Addr, srcPort uint16, dst netip.Addr, dstPort uint16, payload []byte, write func([]byte)) {
	if len(payload) < 12 {
		return
	}
	key := d.cacheKey(payload)
	if key != "" {
		d.mu.Lock()
		entry, ok := d.cache[key]
		d.mu.Unlock()
		if ok && time.Now().Before(entry.expires) {
			resp := append([]byte(nil), entry.resp...)
			copy(resp[:2], payload[:2])
			if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
				write(pkt)
			}
			return
		}
	}
	query := append([]byte(nil), payload...)
	go func() {
		resp, err := d.resolveRaw(query)
		if err != nil || len(resp) < 12 {
			resp = dnsServfail(query)
		} else if d.e.warp != nil {
			d.e.warp.noteDNSResponse(query, resp)
		}
		if err == nil && key != "" && len(resp) >= 12 && resp[3]&0x0f == 0 && binary.BigEndian.Uint16(resp[6:8]) > 0 {
			ttl := dnsMinTTL(resp)
			if ttl > 0 {
				d.mu.Lock()
				if len(d.cache) > 512 {
					d.cache = make(map[string]dnsCacheEntry)
				}
				d.cache[key] = dnsCacheEntry{resp: append([]byte(nil), resp...), expires: time.Now().Add(ttl)}
				d.mu.Unlock()
			}
		}
		if pkt := buildUDPPacket(dst, dstPort, src, srcPort, resp); pkt != nil {
			write(pkt)
		}
	}()
}

func (d *dnsResolver) resolveRaw(query []byte) ([]byte, error) {
	var lastErr error
	for _, server := range d.upstreams {
		resp, err := d.queryUDP(server, query, 1500*time.Millisecond)
		if err == nil && len(resp) >= 12 {
			if len(resp) >= 4 && resp[2]&0x02 != 0 {
				tcpResp, tcpErr := d.queryTCP(server, query, 2*time.Second)
				if tcpErr == nil && len(tcpResp) >= 12 {
					return tcpResp, nil
				}
			}
			return resp, nil
		}
		lastErr = err
	}
	for _, server := range d.upstreams {
		resp, err := d.queryTCP(server, query, 2*time.Second)
		if err == nil && len(resp) >= 12 {
			return resp, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = errors.New("dns: no upstreams")
	}
	return nil, lastErr
}

func (d *dnsResolver) queryUDP(server string, query []byte, timeout time.Duration) ([]byte, error) {
	dialer := net.Dialer{Timeout: timeout}
	ctx, cancel := context.WithTimeout(d.e.ctx, timeout)
	defer cancel()
	conn, err := dialer.DialContext(ctx, "udp", server)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if _, err := conn.Write(query); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return append([]byte(nil), buf[:n]...), nil
}

func (d *dnsResolver) queryTCP(server string, query []byte, timeout time.Duration) ([]byte, error) {
	dialer := net.Dialer{Timeout: timeout}
	ctx, cancel := context.WithTimeout(d.e.ctx, timeout)
	defer cancel()
	conn, err := dialer.DialContext(ctx, "tcp", server)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if len(query) > 65535 {
		return nil, errors.New("dns query too large")
	}
	frame := make([]byte, 2+len(query))
	binary.BigEndian.PutUint16(frame[:2], uint16(len(query)))
	copy(frame[2:], query)
	if _, err := conn.Write(frame); err != nil {
		return nil, err
	}
	var lenBuf [2]byte
	if _, err := io.ReadFull(conn, lenBuf[:]); err != nil {
		return nil, err
	}
	rlen := int(binary.BigEndian.Uint16(lenBuf[:]))
	if rlen <= 0 || rlen > 65535 {
		return nil, errors.New("dns tcp bad length")
	}
	resp := make([]byte, rlen)
	if _, err := io.ReadFull(conn, resp); err != nil {
		return nil, err
	}
	return resp, nil
}

func (e *Engine) proxyDNSTCP(client net.Conn) {
	defer client.Close()
	var lenBuf [2]byte
	for {
		if _, err := io.ReadFull(client, lenBuf[:]); err != nil {
			return
		}
		qlen := int(binary.BigEndian.Uint16(lenBuf[:]))
		if qlen <= 0 || qlen > 65535 {
			return
		}
		query := make([]byte, qlen)
		if _, err := io.ReadFull(client, query); err != nil {
			return
		}
		resp, err := e.dns.resolveRaw(query)
		if err != nil || len(resp) < 12 {
			resp = dnsServfail(query)
		} else if e.warp != nil {
			e.warp.noteDNSResponse(query, resp)
		}
		frame := make([]byte, 2+len(resp))
		binary.BigEndian.PutUint16(frame[:2], uint16(len(resp)))
		copy(frame[2:], resp)
		if _, err := client.Write(frame); err != nil {
			return
		}
	}
}
