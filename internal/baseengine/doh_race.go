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
	"strconv"
	"sync"
	"time"
)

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
