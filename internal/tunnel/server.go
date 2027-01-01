package tunnel

import (
	"context"
	"encoding/binary"
	"fmt"
	"log"
	"net"
	"sync"
	"sync/atomic"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/wire"
)

type Store interface {
	Authenticate(password, deviceID string) (*config.Access, *config.Device, error)
	AssignDevice(access *config.Access, deviceID, hintIP string) (*config.Device, error)
	Touch(accessID, deviceID string, up, down int64)
}

type Server struct {
	Tun    PacketIO
	MTU    int
	DNS    []string
	Store  Store
	Debug  bool
	Subnet *net.IPNet

	mu       sync.RWMutex
	sessions map[string]*Session
	byIP     map[string]*Session
	started  atomic.Bool
	logf     func(string, ...any)
}

type Session struct {
	key      string
	deviceID string
	accessID string
	ip       net.IP
	ch       carrier.Channel
	asm      *wire.Assembler
	out      chan []byte
	raw      bool
	last     atomic.Int64
	closed   chan struct{}
	once     sync.Once
	srv      *Server

	probeMu   sync.Mutex
	probeUp   *probeUpload
	probeBusy atomic.Bool
}

func NewServer(tun PacketIO, st Store, dns []string, mtu int, subnet *net.IPNet) *Server {
	if mtu == 0 {
		mtu = 1280
	}
	return &Server{
		Tun:      tun,
		MTU:      mtu,
		DNS:      dns,
		Store:    st,
		Subnet:   subnet,
		sessions: make(map[string]*Session),
		byIP:     make(map[string]*Session),
		logf:     log.Printf,
	}
}

func (s *Server) Start(ctx context.Context) {
	if s.started.Swap(true) {
		return
	}
	go s.downlink(ctx)
	go s.janitor(ctx)
}

type MemoryTun struct {
	In  chan []byte
	Out chan []byte
}

func NewMemoryTun() *MemoryTun {
	return &MemoryTun{In: make(chan []byte, 256), Out: make(chan []byte, 256)}
}
func (m *MemoryTun) ReadPacket(b []byte) (int, error) {
	p := <-m.In
	return copy(b, p), nil
}
func (m *MemoryTun) WritePacket(b []byte) (int, error) {
	p := append([]byte(nil), b...)
	select {
	case m.Out <- p:
		return len(p), nil
	default:
		return len(p), nil
	}
}
func (m *MemoryTun) Close() error { return nil }

var _ = binary.BigEndian
var _ = fmt.Sprintf
