package baseengine

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"strings"
	"time"
)

func (d *dnsResolver) resolveHostIPv4(host string) []netip.Addr {
	name := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if name == "" {
		return nil
	}
	if parsed, err := netip.ParseAddr(name); err == nil {
		parsed = parsed.Unmap()
		if parsed.Is4() {
			return []netip.Addr{parsed}
		}
		return nil
	}
	d.hostMu.Lock()
	if entry, ok := d.hostIPs[name]; ok && time.Now().Before(entry.expire) {
		ips := append([]netip.Addr(nil), entry.ips...)
		d.hostMu.Unlock()
		return ips
	}
	d.hostMu.Unlock()
	query := buildDNSQueryWire(name)
	if len(query) == 0 {
		return nil
	}
	resp, err := d.resolveProcessed(query)
	if err != nil || len(resp) < 12 {
		return nil
	}
	reorderCleanIPv4(resp)
	var out []netip.Addr
	for _, raw := range extractIPv4Answers(resp) {
		ip := netip.AddrFrom4(raw)
		if !ip.IsValid() || ip.IsLoopback() || ip.IsUnspecified() {
			continue
		}
		out = append(out, ip)
	}
	if len(out) == 0 {
		return nil
	}
	if isYouTubeEcosystem(name) && allAddrsThrottled(out) {
		if extra := d.resolveDiverseIPv4(name); len(extra) > 0 {
			out = mergeDiverseIPv4(out, extra)
		}
	}
	d.hostMu.Lock()
	if len(d.hostIPs) >= 256 {
		d.hostIPs = make(map[string]hostIPEntry)
	}
	d.hostIPs[name] = hostIPEntry{ips: append([]netip.Addr(nil), out...), expire: time.Now().Add(90 * time.Second)}
	d.hostMu.Unlock()
	return out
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
		resp, err := e.dns.resolveProcessed(query)
		if err != nil || len(resp) < 12 {
			resp = dnsServfail(query)
		} else if e.warpRouter() != nil {
			e.warpRouter().noteDNSResponse(query, resp)
		}
		frame := make([]byte, 2+len(resp))
		binary.BigEndian.PutUint16(frame[:2], uint16(len(resp)))
		copy(frame[2:], resp)
		if _, err := client.Write(frame); err != nil {
			return
		}
	}
}
