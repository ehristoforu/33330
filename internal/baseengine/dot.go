package baseengine

import (
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"strconv"
	"sync"
	"time"
)

type dotEndpoint struct {
	host string
	ip   string
	port int
}

func dotEndpointAddr(ep dotEndpoint, overridePort int) string {
	port := overridePort
	if port <= 0 {
		port = ep.port
	}
	if port <= 0 {
		port = 853
	}
	return net.JoinHostPort(ep.ip, strconv.Itoa(port))
}

var dotGeneralPool = []dotEndpoint{
	{host: "common.dot.dns.yandex.net", ip: "77.88.8.8"},
	{host: "dns.adguard-dns.com", ip: "94.140.14.14"},
	{host: "cloudflare-dns.com", ip: "1.1.1.1"},
	{host: "dns.quad9.net", ip: "9.9.9.9"},
	{host: "dns.google", ip: "8.8.8.8"},
	{host: "dns.adguard-dns.com", ip: "94.140.15.15"},
	{host: "common.dot.dns.yandex.net", ip: "77.88.8.1"},
}

const (
	dotPort        = "853"
	dotRaceCount   = 3
	dotStagger     = 80 * time.Millisecond
	dotPerUpstream = 1800 * time.Millisecond
)

func exchangeDoT(parent context.Context, ep dotEndpoint, query []byte, timeout time.Duration) ([]byte, error) {
	return exchangeDoTWithPort(parent, ep, query, timeout, 0)
}

func exchangeDoTWithPort(parent context.Context, ep dotEndpoint, query []byte, timeout time.Duration, overridePort int) ([]byte, error) {
	if len(query) < 12 || len(query) > 65535 {
		return nil, errors.New("dot: bad query")
	}
	ctx, cancel := context.WithTimeout(parent, timeout)
	defer cancel()
	dialer := net.Dialer{Timeout: timeout}
	raw, err := dialer.DialContext(ctx, "tcp", dotEndpointAddr(ep, overridePort))
	if err != nil {
		return nil, err
	}
	conn := tls.Client(raw, &tls.Config{
		ServerName: ep.host,
		MinVersion: tls.VersionTLS12,
	})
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
	if rlen < 12 || rlen > 65535 {
		return nil, errors.New("dot: bad response length")
	}
	body := make([]byte, rlen)
	if _, err := io.ReadFull(conn, body); err != nil {
		return nil, err
	}
	if body[2]&0x80 == 0 {
		return nil, errors.New("dot: invalid dns wire")
	}
	if body[0] != query[0] || body[1] != query[1] {
		return nil, errors.New("dot: txid mismatch")
	}
	rcode := body[3] & 0x0F
	if rcode == 1 || rcode == 2 || rcode == 5 {
		return nil, errors.New("dot: dns rcode")
	}
	return body, nil
}

func (d *dnsResolver) raceDoT(parent context.Context, query []byte) ([]byte, error) {
	pool := dotGeneralPool
	var lastErr error
	for start := 0; start < len(pool); start += dotRaceCount {
		end := start + dotRaceCount
		if end > len(pool) {
			end = len(pool)
		}
		batch := pool[start:end]
		ctx, cancel := context.WithCancel(parent)
		type outcome struct {
			resp []byte
			err  error
		}
		results := make(chan outcome, len(batch))
		var wg sync.WaitGroup
		for i, ep := range batch {
			wg.Add(1)
			go func(idx int, target dotEndpoint) {
				defer wg.Done()
				if idx > 0 {
					timer := time.NewTimer(time.Duration(idx) * dotStagger)
					select {
					case <-timer.C:
					case <-ctx.Done():
						timer.Stop()
						return
					}
				}
				resp, err := exchangeDoTWithPort(ctx, target, query, dotPerUpstream, d.cfg.DoTPort)
				results <- outcome{resp: resp, err: err}
			}(i, ep)
		}
		go func() {
			wg.Wait()
			close(results)
		}()
		for res := range results {
			if res.err == nil && res.resp != nil {
				cancel()
				return res.resp, nil
			}
			if res.err != nil {
				lastErr = res.err
			}
		}
		cancel()
		if lastErr == nil {
			lastErr = errors.New("dot: no valid response")
		}
	}
	return nil, lastErr
}
