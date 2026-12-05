package tunnel

import (
	"context"
	"net"
	"testing"
	"time"

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
)

// chanConn is an in-memory carrier.Channel pair.
type chanConn struct {
	in  chan []byte
	out chan []byte
}

func (c *chanConn) Send(_ context.Context, p []byte) error {
	cp := append([]byte(nil), p...)
	select {
	case c.out <- cp:
		return nil
	case <-time.After(time.Second):
		return context.DeadlineExceeded
	}
}

func (c *chanConn) Recv(ctx context.Context) ([]byte, error) {
	select {
	case p := <-c.in:
		return p, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func (c *chanConn) Close() error { return nil }

type fakeStore struct{}

func (fakeStore) Authenticate(password, deviceID string) (*config.Access, *config.Device, error) {
	return &config.Access{ID: "a1", Password: password}, &config.Device{ID: deviceID}, nil
}

func (fakeStore) AssignDevice(a *config.Access, deviceID, hint string) (*config.Device, error) {
	return &config.Device{ID: deviceID, IP: "10.77.0.2"}, nil
}

func (fakeStore) Touch(string, string, int64, int64) {}

func ipPacket(dst string) []byte {
	p := make([]byte, 20)
	p[0] = 0x45
	p[2], p[3] = 0, 20
	copy(p[16:20], net.ParseIP(dst).To4())
	return p
}

func TestPipelineHandshakeAndBidirectionalPackets(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	clientSide := &chanConn{in: make(chan []byte, 16), out: make(chan []byte, 16)}
	serverSide := &chanConn{in: clientSide.out, out: clientSide.in}

	serverTun := NewMemoryTun()
	server := NewServer(serverTun, fakeStore{}, []string{"1.1.1.1"}, 1280, mustCIDR("10.77.0.0/16"))
	server.Start(ctx)
	go func() { _ = server.Serve(ctx, serverSide, "test") }()

	clientTun := NewMemoryTun()
	prof := config.Profile{
		Server: config.Server{Password: "pw", Host: "x", Port: 1},
		Mode:   "raw",
	}
	client := NewClient(prof, "device-1")
	client.Channel = clientSide
	if err := client.Connect(ctx); err != nil {
		t.Fatalf("connect: %v", err)
	}
	if client.Conf.IP != "10.77.0.2" {
		t.Fatalf("unexpected ip: %s", client.Conf.IP)
	}
	go func() { _ = client.Run(ctx, clientTun) }()

	// Uplink: client TUN -> server TUN.
	up := ipPacket("1.1.1.1")
	copy(up[12:16], net.ParseIP("10.77.0.2").To4()) // raw-сервер проверяет source IP
	clientTun.In <- up
	select {
	case got := <-serverTun.Out:
		if len(got) < 20 || got[0]>>4 != 4 {
			t.Fatalf("bad uplink packet: %x", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("server did not receive uplink packet")
	}

	// Downlink: server TUN -> client TUN.
	down := ipPacket("10.77.0.2")
	serverTun.In <- down
	select {
	case got := <-clientTun.Out:
		if len(got) < 20 {
			t.Fatalf("bad downlink packet: %x", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("client did not receive downlink packet")
	}
}

func mustCIDR(s string) *net.IPNet {
	_, n, err := net.ParseCIDR(s)
	if err != nil {
		panic(err)
	}
	return n
}

var _ carrier.Channel = (*chanConn)(nil)
