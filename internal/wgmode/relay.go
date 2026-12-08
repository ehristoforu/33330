package wgmode

import (
	"context"
	"errors"
	"fmt"
	"net"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

// relayChunkSize — сколько пакетов подряд в один DTLS-воркер до переключения.
// Как в qWDTT: крупные пакеты держим дольше, мелкие (ACK) переключаем быстро.
func relayChunkSize(n int) int {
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

type relayWorker struct {
	conn  net.Conn
	up    atomic.Int64
	down  atomic.Int64
	alive atomic.Bool
}

// Relay — локальный UDP-мост между WireGuard-устройством и группой DTLS-
// потоков: chunk-affinity отправка, fan-in приём, статистика по потокам.
type Relay struct {
	lc      *net.UDPConn
	addr    string
	planned int
	ctx     context.Context

	mu      sync.Mutex
	workers []*relayWorker
	cur     int
	chunk   int

	peer   atomic.Pointer[net.UDPAddr]
	closed chan struct{}
	once   sync.Once

	firstUp   atomic.Bool
	firstDown atomic.Bool
}

// NewRelay биндит локальный UDP-порт (SO_REUSEADDR, как в qWDTT).
func NewRelay(ctx context.Context, addr string, planned int) (*Relay, error) {
	lconf := net.ListenConfig{Control: func(_, _ string, c syscall.RawConn) error {
		var serr error
		if err := c.Control(func(fd uintptr) {
			serr = syscall.SetsockoptInt(int(fd), syscall.SOL_SOCKET, syscall.SO_REUSEADDR, 1)
		}); err != nil {
			return err
		}
		return serr
	}}
	pc, err := lconf.ListenPacket(ctx, "udp", addr)
	if err != nil {
		return nil, err
	}
	r := &Relay{
		lc:      pc.(*net.UDPConn),
		addr:    addr,
		planned: planned,
		ctx:     ctx,
		closed:  make(chan struct{}),
	}
	fmt.Printf("STAGE|wg|relay|%s\n", addr)
	go r.readLocal()
	go r.statsLoop()
	return r, nil
}

func (r *Relay) Addr() string { return r.addr }

// Add подключает ещё один DTLS-воркер и запускает его приём/keepalive.
func (r *Relay) Add(c net.Conn) { r.add(c, true) }

// AddRaw подключает поток без 0xFF-keepalive: внешний WireGuard-сервер
// (mode=warp) такие пакеты не понимает.
func (r *Relay) AddRaw(c net.Conn) { r.add(c, false) }

func (r *Relay) add(c net.Conn, keepalive bool) {
	w := &relayWorker{conn: c}
	w.alive.Store(true)
	r.mu.Lock()
	r.workers = append(r.workers, w)
	ready := len(r.workers)
	planned := r.planned
	r.mu.Unlock()
	fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
	go r.readRemote(w)
	if keepalive {
		go Keepalive(r.ctx, c)
	}
}

func (r *Relay) readLocal() {
	buf := make([]byte, 65536)
	for {
		n, addr, err := r.lc.ReadFromUDP(buf)
		if err != nil {
			select {
			case <-r.closed:
				return
			default:
				continue
			}
		}
		r.peer.Store(addr)
		if r.firstUp.CompareAndSwap(false, true) {
			fmt.Printf("STAGE|wg|relay up=%d\n", n)
		}
		p := append([]byte(nil), buf[:n]...)
		if err := r.send(p); err != nil {
			fmt.Printf("STAGE|wg|relay send: %v\n", err)
		}
	}
}

func (r *Relay) send(p []byte) error {
	r.mu.Lock()
	n := len(r.workers)
	if n == 0 {
		r.mu.Unlock()
		return errors.New("wgmode: no workers")
	}
	if r.chunk <= 0 {
		r.cur = (r.cur + 1) % n
		r.chunk = relayChunkSize(len(p))
	}
	idx := r.cur % n
	r.chunk--
	ws := r.workers
	r.mu.Unlock()
	for i := 0; i < n; i++ {
		w := ws[(idx+i)%n]
		if !w.alive.Load() {
			continue
		}
		_ = w.conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		if _, err := w.conn.Write(p); err == nil {
			w.up.Add(int64(len(p)))
			return nil
		}
	}
	return errors.New("wgmode: all workers failed")
}

func (r *Relay) readRemote(w *relayWorker) {
	buf := make([]byte, 65536)
	for {
		_ = w.conn.SetReadDeadline(time.Now().Add(35 * time.Second))
		n, err := w.conn.Read(buf)
		if err != nil {
			if ne, ok := err.(net.Error); ok && ne.Timeout() {
				continue
			}
			w.alive.Store(false)
			fmt.Printf("STAGE|wg|relay recv: %v\n", err)
			return
		}
		if n == 1 && buf[0] == 0xFF {
			continue
		}
		if r.firstDown.CompareAndSwap(false, true) {
			fmt.Printf("STAGE|wg|relay down=%d\n", n)
		}
		dst := r.peer.Load()
		if dst == nil {
			continue
		}
		_ = r.lc.SetWriteDeadline(time.Now().Add(10 * time.Second))
		if _, err := r.lc.WriteToUDP(buf[:n], dst); err == nil {
			w.down.Add(int64(n))
		}
	}
}

func (r *Relay) statsLoop() {
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-r.closed:
			return
		case <-t.C:
			r.mu.Lock()
			ready := len(r.workers)
			planned := r.planned
			ws := append([]*relayWorker(nil), r.workers...)
			r.mu.Unlock()
			fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
			for i, w := range ws {
				fmt.Printf("STAGE|worker|%d|up=%d|down=%d\n", i, w.up.Load(), w.down.Load())
			}
		}
	}
}

func (r *Relay) Close() error {
	r.once.Do(func() {
		close(r.closed)
		r.mu.Lock()
		ws := append([]*relayWorker(nil), r.workers...)
		r.mu.Unlock()
		for _, w := range ws {
			_ = w.conn.Close()
		}
		_ = r.lc.Close()
	})
	return nil
}
