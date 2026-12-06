package tunnel

import (
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/wire"
)

// Probe-подпротокол: клиент явно просит ping/geo/скорость, сервер отвечает
// только ему. Кадры TypeProbe не отправляются без запроса, поэтому старые
// клиенты их никогда не видят.

const probeMaxBytes = 8 << 20

type probeUpload struct {
	total int64
	bytes int64
	seen  map[uint32]struct{}
	start time.Time
}

func (s *Server) handleProbeControl(sess *Session, seq uint32, msg string) {
	parts := strings.Split(msg, "|")
	if len(parts) < 3 || parts[0] != "PROBE" || parts[1] != "1" {
		return
	}
	switch parts[2] {
	case "ping":
		nonce := ""
		if len(parts) > 3 {
			nonce = parts[3]
		}
		enqueueProbe(sess, probeControl("PROBEOK|1|ping|"+nonce, seq))
	case "geo":
		go func() {
			ip, country, err := probeGeo()
			if err != nil {
				enqueueProbe(sess, probeControl("PROBEERR|1|geo", 0))
				return
			}
			body, _ := json.Marshal(map[string]string{"ip": ip, "country": country})
			enqueueProbe(sess, probeControl("PROBEOK|1|geo|"+string(body), 0))
		}()
	case "down":
		n := probeBytes(parts)
		if n > 0 && sess.probeBusy.CompareAndSwap(false, true) {
			go func() {
				defer sess.probeBusy.Store(false)
				s.probeDownload(sess, n)
			}()
		}
	case "up":
		n := probeBytes(parts)
		if n <= 0 {
			return
		}
		sess.probeMu.Lock()
		sess.probeUp = &probeUpload{
			total: n,
			seen:  make(map[uint32]struct{}),
			start: time.Now(),
		}
		sess.probeMu.Unlock()
	case "updone":
		sess.probeMu.Lock()
		u := sess.probeUp
		sess.probeUp = nil
		sess.probeMu.Unlock()
		if u == nil {
			enqueueProbe(sess, probeControl("PROBEERR|1|up", 0))
			return
		}
		ms := time.Since(u.start).Milliseconds()
		enqueueProbe(sess, probeControl(fmt.Sprintf("PROBEOK|1|up|%d|%d", u.bytes, ms), 0))
	}
}

func (s *Server) handleProbeBulk(sess *Session, f wire.Frame) {
	if len(f.Payload) < 4 {
		return
	}
	idx := binary.BigEndian.Uint32(f.Payload[:4])
	n := int64(len(f.Payload) - 4)
	sess.probeMu.Lock()
	u := sess.probeUp
	if u != nil {
		if _, ok := u.seen[idx]; !ok {
			u.seen[idx] = struct{}{}
			u.bytes += n
		}
	}
	sess.probeMu.Unlock()
}

func (s *Server) probeDownload(sess *Session, total int64) {
	const chunk = wire.MaxPayload - 4
	var sent, idx int64
	for sent < total {
		size := int64(chunk)
		if rem := total - sent; rem < size {
			size = rem
		}
		payload := make([]byte, 4+size)
		binary.BigEndian.PutUint32(payload[:4], uint32(idx))
		for i := int64(4); i < int64(len(payload)); i++ {
			payload[i] = byte(i*31 + idx)
		}
		f := wire.Frame{Type: wire.TypeProbe, Seq: uint32(idx), FragTotal: 1, Payload: payload}
		b, err := f.Marshal()
		if err != nil {
			break
		}
		if !enqueueProbe(sess, b) {
			return
		}
		sent += size
		idx++
	}
	enqueueProbe(sess, probeControl(fmt.Sprintf("PROBEOK|1|down|%d|%d", total, 0), 0))
}

func probeBytes(parts []string) int64 {
	if len(parts) < 4 {
		return 0
	}
	n, err := strconv.ParseInt(parts[3], 10, 64)
	if err != nil || n <= 0 || n > probeMaxBytes {
		return 0
	}
	return n
}

func probeControl(msg string, seq uint32) []byte {
	b, err := (wire.Frame{Type: wire.TypeControl, Seq: seq, FragTotal: 1, Payload: []byte(msg)}).Marshal()
	if err != nil {
		return nil
	}
	return b
}

func enqueueProbe(sess *Session, b []byte) bool {
	if len(b) == 0 {
		return false
	}
	select {
	case sess.out <- b:
		return true
	case <-sess.closed:
		return false
	case <-time.After(10 * time.Second):
		return false
	}
}

var geoCache struct {
	mu      sync.Mutex
	ip      string
	country string
	at      time.Time
}

func probeGeo() (string, string, error) {
	geoCache.mu.Lock()
	if !geoCache.at.IsZero() && time.Since(geoCache.at) < 10*time.Minute && geoCache.ip != "" {
		ip, c := geoCache.ip, geoCache.country
		geoCache.mu.Unlock()
		return ip, c, nil
	}
	geoCache.mu.Unlock()

	client := &http.Client{Timeout: 6 * time.Second}
	resp, err := client.Get("https://www.cloudflare.com/cdn-cgi/trace")
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if err != nil {
		return "", "", err
	}
	var ip, country string
	for _, line := range strings.Split(string(body), "\n") {
		switch {
		case strings.HasPrefix(line, "ip="):
			ip = strings.TrimPrefix(line, "ip=")
		case strings.HasPrefix(line, "loc="):
			country = strings.TrimPrefix(line, "loc=")
		}
	}
	if ip == "" {
		return "", "", fmt.Errorf("probe: geo без ip")
	}
	geoCache.mu.Lock()
	geoCache.ip, geoCache.country, geoCache.at = ip, country, time.Now()
	geoCache.mu.Unlock()
	return ip, country, nil
}
