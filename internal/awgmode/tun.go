package awgmode

import (
	"os"
	"sync"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
)

type fdTun struct {
	f    *os.File
	mtu  int
	name string
	ev   chan tun.Event
	once sync.Once
}

func newFdTun(f *os.File, mtu int) *fdTun {
	if mtu <= 0 {
		mtu = 1280
	}
	ev := make(chan tun.Event, 4)
	ev <- tun.EventUp
	return &fdTun{f: f, mtu: mtu, name: "framecraft", ev: ev}
}

func (t *fdTun) File() *os.File { return t.f }

func (t *fdTun) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	n, err := t.f.Read(bufs[0][offset:])
	if err != nil {
		return 0, err
	}
	sizes[0] = n
	return 1, nil
}

func (t *fdTun) Write(bufs [][]byte, offset int) (int, error) {
	for _, b := range bufs {
		if len(b) <= offset {
			continue
		}
		if _, err := t.f.Write(b[offset:]); err != nil {
			return 0, err
		}
	}
	return len(bufs), nil
}

func (t *fdTun) MTU() (int, error)        { return t.mtu, nil }
func (t *fdTun) Name() (string, error)    { return t.name, nil }
func (t *fdTun) Events() <-chan tun.Event { return t.ev }
func (t *fdTun) Close() error {
	t.once.Do(func() { close(t.ev) })
	return t.f.Close()
}
func (t *fdTun) BatchSize() int { return 1 }

var _ tun.Device = (*fdTun)(nil)

func keepaliveInterval(n int) int {
	if n <= 0 {
		return 25
	}
	return n
}

func statsLoop(ctxDone <-chan struct{}, get func() (string, error), logf func(string, ...any), interval time.Duration) {
	if logf == nil {
		return
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	var last string
	for {
		select {
		case <-ctxDone:
			return
		case <-ticker.C:
		}
		raw, err := get()
		if err != nil {
			continue
		}
		var hs, tx, rx string
		for _, line := range splitLines(raw) {
			k, v, ok := cutOnce(line, "=")
			if !ok {
				continue
			}
			switch k {
			case "last_handshake_time_sec":
				hs = v
			case "tx_bytes":
				tx = v
			case "rx_bytes":
				rx = v
			}
		}
		cur := "hs=" + hs + " tx=" + tx + " rx=" + rx
		if cur == last {
			continue
		}
		last = cur
		logf("STATS|%s", cur)
	}
}
