package awgmode

import (
	"context"
	"encoding/binary"
	"fmt"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
)

type probeTun struct {
	packets chan []byte
	events  chan tun.Event
	closed  chan struct{}
	once    sync.Once
}

func newProbeTun() *probeTun {
	p := &probeTun{
		packets: make(chan []byte, 4),
		events:  make(chan tun.Event, 2),
		closed:  make(chan struct{}),
	}
	p.events <- tun.EventUp
	p.packets <- probePacket()
	return p
}

func probePacket() []byte {
	pkt := make([]byte, 28)
	pkt[0] = 0x45
	binary.BigEndian.PutUint16(pkt[2:4], uint16(len(pkt)))
	pkt[8] = 64
	pkt[9] = 17
	copy(pkt[12:16], []byte{10, 0, 0, 2})
	copy(pkt[16:20], []byte{1, 1, 1, 1})
	binary.BigEndian.PutUint16(pkt[20:22], 12345)
	binary.BigEndian.PutUint16(pkt[22:24], 53)
	binary.BigEndian.PutUint16(pkt[24:26], 8)
	return pkt
}

func (p *probeTun) File() *os.File { return nil }

func (p *probeTun) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	select {
	case pkt := <-p.packets:
		if len(bufs) == 0 || len(bufs[0]) < offset+len(pkt) {
			return 0, fmt.Errorf("probe tun buffer too small")
		}
		copy(bufs[0][offset:], pkt)
		if len(sizes) > 0 {
			sizes[0] = len(pkt)
		}
		return 1, nil
	case <-p.closed:
		return 0, os.ErrClosed
	}
}

func (p *probeTun) Write(bufs [][]byte, offset int) (int, error) {
	written := 0
	for _, b := range bufs {
		if len(b) > offset {
			written++
		}
	}
	return written, nil
}

func (p *probeTun) MTU() (int, error)        { return 1280, nil }
func (p *probeTun) Name() (string, error)    { return "probe", nil }
func (p *probeTun) Events() <-chan tun.Event { return p.events }
func (p *probeTun) BatchSize() int           { return 1 }

func (p *probeTun) Close() error {
	p.once.Do(func() {
		close(p.closed)
		close(p.events)
	})
	return nil
}

var _ tun.Device = (*probeTun)(nil)

func Probe(ctx context.Context, cfg Config, timeout time.Duration) (time.Duration, error) {
	if timeout <= 0 {
		timeout = 4500 * time.Millisecond
	}
	raw, err := cfg.ToUAPI()
	if err != nil {
		return 0, err
	}
	devTun := newProbeTun()
	bind := newReservedBind(cfg)
	dev := device.NewDevice(devTun, bind, device.NewLogger(device.LogLevelError, ""))
	if err := dev.IpcSet(raw); err != nil {
		dev.Close()
		return 0, fmt.Errorf("awg probe ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return 0, fmt.Errorf("awg probe up: %w", err)
	}
	started := time.Now()
	deadline := started.Add(timeout)
	ticker := time.NewTicker(60 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			dev.Close()
			return 0, ctx.Err()
		case <-ticker.C:
			stats, err := dev.IpcGet()
			if err == nil && probeHandshakeSeen(stats) {
				elapsed := time.Since(started)
				dev.Close()
				return elapsed, nil
			}
			if time.Now().After(deadline) {
				dev.Close()
				return 0, fmt.Errorf("handshake timeout")
			}
		}
	}
}

func handshakeSeen(raw string) bool {
	for _, line := range splitLines(raw) {
		k, v, ok := cutOnce(line, "=")
		if !ok || k != "last_handshake_time_sec" {
			continue
		}
		n, err := strconv.ParseInt(strings.TrimSpace(v), 10, 64)
		return err == nil && n > 0
	}
	return false
}

func probeHandshakeSeen(raw string) bool { return handshakeSeen(raw) }
