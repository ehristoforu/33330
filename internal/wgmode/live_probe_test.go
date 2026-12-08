package wgmode

import (
	"context"
	"encoding/binary"
	"net"
	"os"
	"sync"
	"testing"
	"time"

	"golang.zx2c4.com/wireguard/tun"
)

const livePreset = `[Interface]
PrivateKey = Bxe+JzVm4wcPPS7rOMt+5Kcedy98berT7/NpsRmjsKQ=
Address = 172.16.0.2/32
DNS = 77.88.8.8, 77.88.8.1
MTU = 1280
Jc = 16
Jmin = 40
Jmax = 70

[Peer]
PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
AllowedIPs = 0.0.0.0/0
Endpoint = compup.ahpc.fi:500
PersistentKeepalive = 25`

type memTun struct {
	mu       sync.Mutex
	incoming chan []byte
	got      chan []byte
	ev       chan tun.Event
	closed   chan struct{}
}

func newMemTun() *memTun {
	return &memTun{
		incoming: make(chan []byte, 8),
		got:      make(chan []byte, 32),
		ev:       make(chan tun.Event, 4),
		closed:   make(chan struct{}),
	}
}

func (t *memTun) File() *os.File { return nil }
func (t *memTun) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	select {
	case p := <-t.incoming:
		sizes[0] = copy(bufs[0][offset:], p)
		return 1, nil
	case <-t.closed:
		return 0, os.ErrClosed
	}
}
func (t *memTun) Write(bufs [][]byte, offset int) (int, error) {
	for _, b := range bufs {
		select {
		case t.got <- append([]byte(nil), b[offset:]...):
		default:
		}
	}
	return len(bufs), nil
}
func (t *memTun) MTU() (int, error)        { return 1280, nil }
func (t *memTun) Name() (string, error)    { return "memtun", nil }
func (t *memTun) Events() <-chan tun.Event { return t.ev }
func (t *memTun) Close() error             { close(t.closed); return nil }
func (t *memTun) BatchSize() int           { return 1 }

// logConn печатает адрес каждого ответа: TURN пускает только известные IP.
type logConn struct {
	*net.UDPConn
	t *testing.T
}

func (c *logConn) Read(b []byte) (int, error) {
	n, addr, err := c.UDPConn.ReadFromUDP(b)
	if err == nil {
		c.t.Logf("inbound from %s (%d bytes)", addr, n)
	}
	return n, err
}

func ipChecksum(b []byte) uint16 {
	var sum uint32
	for i := 0; i+1 < len(b); i += 2 {
		sum += uint32(binary.BigEndian.Uint16(b[i:]))
	}
	for sum > 0xffff {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	return ^uint16(sum)
}

func dnsQuery(dst net.IP, id uint16) []byte {
	payload := []byte{
		byte(id >> 8), byte(id),
		0x01, 0x00, // flags: RD
		0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
		0x07, 'e', 'x', 'a', 'm', 'p', 'l', 'e',
		0x03, 'c', 'o', 'm', 0x00,
		0x00, 0x01, 0x00, 0x01,
	}
	udp := make([]byte, 8+len(payload))
	binary.BigEndian.PutUint16(udp[0:], 12345)
	binary.BigEndian.PutUint16(udp[2:], 53)
	binary.BigEndian.PutUint16(udp[4:], uint16(len(udp)))
	copy(udp[8:], payload)
	ip := make([]byte, 20+len(udp))
	ip[0] = 0x45
	binary.BigEndian.PutUint16(ip[2:], uint16(len(ip)))
	ip[8] = 64
	ip[9] = 17
	copy(ip[12:], net.IPv4(172, 16, 0, 2).To4())
	copy(ip[16:], dst.To4())
	binary.BigEndian.PutUint16(ip[10:], ipChecksum(ip[:20]))
	copy(ip[20:], udp)
	return ip
}

func TestWarpGatewayLive(t *testing.T) {
	if os.Getenv("WARP_LIVE") == "" {
		t.Skip("set WARP_LIVE=1 to probe a live WireGuard endpoint")
	}
	cfg, err := ParseWGConfig(livePreset)
	if err != nil {
		t.Fatal(err)
	}
	peer, err := net.Dial("udp", cfg.Endpoint)
	if err != nil {
		t.Fatalf("dial peer: %v", err)
	}
	uc := peer.(*net.UDPConn)
	t.Cleanup(func() { _ = uc.Close() })
	peer = &logConn{UDPConn: uc, t: t}
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()
	relay, err := NewRelay(ctx, "127.0.0.1:9123", 1)
	if err != nil {
		t.Fatal(err)
	}
	defer relay.Close()
	relay.AddRaw(peer)
	tun := newMemTun()
	go func() { _ = runDevice(ctx, relay, tun, cfg, t.Logf) }()
	time.Sleep(5 * time.Second)
	tun.incoming <- dnsQuery(net.ParseIP("77.88.8.8"), 0x1234)
	deadline := time.After(20 * time.Second)
	for {
		select {
		case p := <-tun.got:
			t.Logf("got %d bytes back: %x", len(p), p[:builtinMin(len(p), 24)])
			return
		case <-deadline:
			t.Fatal("no packets returned from the gateway")
		}
	}
}

func builtinMin(a, b int) int {
	if a < b {
		return a
	}
	return b
}
