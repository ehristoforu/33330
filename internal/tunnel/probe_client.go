package tunnel

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/unitt/unitt/internal/wire"
)

// ProbeResult — итог проверки после подключения. Supported=false означает,
// что сервер не понимает probe (сторонний qWDTT), и цифры показывать нельзя.
type ProbeResult struct {
	Supported bool
	Inet      bool
	PingMS    int64
	IP        string
	Country   string
	DownMbps  float64
	UpMbps    float64
	Err       string
}

func (c *Client) deliverProbe(f wire.Frame) {
	switch f.Type {
	case wire.TypeProbe:
		if len(f.Payload) > 4 {
			c.probeDown.Add(int64(len(f.Payload) - 4))
		}
	case wire.TypeControl:
		s := string(f.Payload)
		if strings.HasPrefix(s, "PROBEOK|") || strings.HasPrefix(s, "PROBEERR|") {
			select {
			case c.probeCh <- s:
			default:
			}
		}
	}
}

// Probe проверяет туннель: ping, exit IP/страну, скорость вниз и вверх.
// Запросы идут по тому же каналу, что и данные, — это реальный тракт VPN.
func (c *Client) Probe(ctx context.Context, downBytes, upBytes int64) ProbeResult {
	if downBytes <= 0 {
		downBytes = 2 << 20
	}
	if downBytes > probeMaxBytes {
		downBytes = probeMaxBytes
	}
	if upBytes <= 0 {
		upBytes = 512 << 10
	}
	if upBytes > probeMaxBytes {
		upBytes = probeMaxBytes
	}
	c.drainProbe()

	res := ProbeResult{}
	var ping bool
	var serverErr string
	for attempt := 0; attempt < 2; attempt++ {
		nonce := fmt.Sprintf("%d", time.Now().UnixNano())
		start := time.Now()
		if err := c.sendControl(ctx, "PROBE|1|ping|"+nonce, c.seq.Add(1)); err != nil {
			res.Err = err.Error()
			return res
		}
		line, ok := c.waitProbe(ctx, 4*time.Second, "PROBEOK|1|ping|"+nonce)
		if ok {
			res.PingMS = time.Since(start).Milliseconds()
			ping = true
			break
		}
		if strings.HasPrefix(line, "PROBEERR|") {
			serverErr = strings.TrimPrefix(line, "PROBEERR|")
			break
		}
	}
	if !ping {
		// Отличаем «сервер не понимает probe» (тишина) от «сервер ответил
		// ошибкой»: во втором случае обновление сервера не поможет.
		if serverErr != "" {
			res.Err = "server:" + serverErr
		} else {
			res.Err = "unsupported"
		}
		return res
	}
	res.Supported = true

	if err := c.sendControl(ctx, "PROBE|1|geo", c.seq.Add(1)); err == nil {
		if line, ok := c.waitProbe(ctx, 8*time.Second, "PROBEOK|1|geo|"); ok {
			if parts := strings.SplitN(line, "|", 4); len(parts) == 4 {
				var geo struct {
					IP      string `json:"ip"`
					Country string `json:"country"`
				}
				if json.Unmarshal([]byte(parts[3]), &geo) == nil {
					res.IP, res.Country = geo.IP, geo.Country
				}
			}
		}
	}
	// Интернет считаем рабочим только если сервер реально сходил наружу
	// (geo). Ping доказывает лишь доступность самого сервера.
	res.Inet = res.IP != ""

	c.probeDown.Store(0)
	if err := c.sendControl(ctx, fmt.Sprintf("PROBE|1|down|%d", downBytes), c.seq.Add(1)); err == nil {
		start := time.Now()
		if _, ok := c.waitProbe(ctx, 25*time.Second, "PROBEOK|1|down|"); ok {
			elapsed := time.Since(start).Seconds()
			got := c.probeDown.Load()
			if elapsed > 0 && got > 0 {
				res.DownMbps = float64(got*8) / elapsed / 1e6
			}
		}
	}

	start := time.Now()
	if err := c.sendProbeUpload(ctx, upBytes); err == nil {
		if err := c.sendControl(ctx, "PROBE|1|updone", c.seq.Add(1)); err == nil {
			if _, ok := c.waitProbe(ctx, 20*time.Second, "PROBEOK|1|up|"); ok {
				if elapsed := time.Since(start).Seconds(); elapsed > 0 {
					res.UpMbps = float64(upBytes*8) / elapsed / 1e6
				}
			}
		}
	}
	return res
}

func (c *Client) sendProbeUpload(ctx context.Context, total int64) error {
	const chunk = wire.MaxPayload - 4
	sctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	var sent int64
	var idx uint32
	payload := make([]byte, wire.MaxPayload)
	for sent < total {
		size := int64(chunk)
		if rem := total - sent; rem < size {
			size = rem
		}
		binary.BigEndian.PutUint32(payload[:4], idx)
		for i := int64(4); i < 4+size; i++ {
			payload[i] = byte(i*31 + int64(idx))
		}
		b, err := (wire.Frame{Type: wire.TypeProbe, Seq: idx, FragTotal: 1, Payload: payload[:4+size]}).Marshal()
		if err != nil {
			return err
		}
		if err := c.sendRaw(sctx, b); err != nil {
			return err
		}
		sent += size
		idx++
		if idx%64 == 0 {
			time.Sleep(time.Millisecond)
		}
	}
	return nil
}

func (c *Client) waitProbe(ctx context.Context, timeout time.Duration, prefix string) (string, bool) {
	timer := time.NewTimer(timeout)
	defer timer.Stop()
	for {
		select {
		case <-ctx.Done():
			return "", false
		case <-timer.C:
			return "", false
		case line := <-c.probeCh:
			if strings.HasPrefix(line, "PROBEERR|") {
				return line, false
			}
			if strings.HasPrefix(line, prefix) {
				return line, true
			}
		}
	}
}

func (c *Client) drainProbe() {
	for {
		select {
		case <-c.probeCh:
		default:
			return
		}
	}
}
