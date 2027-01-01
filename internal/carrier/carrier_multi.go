package carrier

import (
	"context"
	"errors"
	"fmt"
	"sync"
	"sync/atomic"
	"time"
)

func chunkSize(n int) int {
	switch {
	case n > 1100:
		return 64
	case n >= 701:
		return 24
	case n >= 301:
		return 8
	case n >= 101:
		return 3
	default:
		return 1
	}
}

type workerStat struct {
	up   atomic.Int64
	down atomic.Int64
}

type recvMsg struct {
	p   []byte
	err error
}

type multiChannel struct {
	mu        sync.Mutex
	workers   []Channel
	stats     []*workerStat
	dead      int
	planned   int
	prime     []byte
	sendIdx   int
	cur       int
	chunk     int
	recvCh    chan recvMsg
	closed    chan struct{}
	closeOnce sync.Once
	cancel    context.CancelFunc
}

func newMultiChannel(first Channel, planned int, cancel context.CancelFunc) *multiChannel {
	m := &multiChannel{
		recvCh:  make(chan recvMsg, 64),
		closed:  make(chan struct{}),
		planned: planned,
		cancel:  cancel,
	}
	fmt.Printf("STAGE|disp|planned=%d\n", planned)
	m.add(first)
	go m.statsLoop()
	return m
}

func (m *multiChannel) add(w Channel) {
	m.mu.Lock()
	idx := len(m.workers)
	m.workers = append(m.workers, w)
	st := &workerStat{}
	m.stats = append(m.stats, st)
	prime := m.prime
	ready := len(m.workers)
	planned := m.planned
	m.mu.Unlock()
	if idx > 0 && prime != nil {
		_ = w.Send(context.Background(), prime)
	}
	go m.pump(w, st)
	fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
}

func (m *multiChannel) pump(w Channel, st *workerStat) {
	for {
		p, err := w.Recv(context.Background())
		if err != nil {
			m.mu.Lock()
			m.dead++
			m.mu.Unlock()
			select {
			case m.recvCh <- recvMsg{err: err}:
			case <-m.closed:
			}
			return
		}
		st.down.Add(int64(len(p)))
		select {
		case m.recvCh <- recvMsg{p: p}:
		case <-m.closed:
			return
		}
	}
}

func (m *multiChannel) Send(ctx context.Context, p []byte) error {
	m.mu.Lock()
	n := len(m.workers)
	if n == 0 {
		m.mu.Unlock()
		return errors.New("carrier: no workers")
	}
	if m.chunk <= 0 {
		m.cur = (m.cur + 1) % n
		m.chunk = chunkSize(len(p))
	}
	idx := m.cur % n
	m.chunk--
	w := m.workers[idx]
	st := m.stats[idx]
	workers := m.workers
	stats := m.stats
	m.mu.Unlock()
	if err := w.Send(ctx, p); err == nil {
		st.up.Add(int64(len(p)))
		return nil
	}
	for i := 1; i < len(workers); i++ {
		j := (idx + i) % len(workers)
		if err := workers[j].Send(ctx, p); err == nil {
			stats[j].up.Add(int64(len(p)))
			return nil
		}
	}
	return errors.New("carrier: all workers failed")
}

func (m *multiChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		select {
		case r := <-m.recvCh:
			if r.err != nil {
				m.mu.Lock()
				all := m.dead >= len(m.workers)
				m.mu.Unlock()
				if all {
					return nil, r.err
				}
				continue
			}
			return r.p, nil
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-m.closed:
			return nil, errors.New("carrier: closed")
		}
	}
}

func (m *multiChannel) Prime(ctx context.Context, auth []byte) error {
	m.mu.Lock()
	m.prime = append([]byte(nil), auth...)
	extras := append([]Channel(nil), m.workers...)
	m.mu.Unlock()
	for _, w := range extras[1:] {
		_ = w.Send(ctx, auth)
	}
	return nil
}

func (m *multiChannel) statsLoop() {
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-m.closed:
			return
		case <-t.C:
			m.mu.Lock()
			ready := len(m.workers)
			planned := m.planned
			stats := append([]*workerStat(nil), m.stats...)
			m.mu.Unlock()
			fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
			for i, st := range stats {
				fmt.Printf("STAGE|worker|%d|up=%d|down=%d\n", i, st.up.Load(), st.down.Load())
			}
		}
	}
}

func (m *multiChannel) Close() error {
	m.closeOnce.Do(func() {
		close(m.closed)
		if m.cancel != nil {
			m.cancel()
		}
		m.mu.Lock()
		ws := append([]Channel(nil), m.workers...)
		m.mu.Unlock()
		for _, w := range ws {
			_ = w.Close()
		}
	})
	return nil
}
