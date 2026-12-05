package wgmode

import (
	"context"
	"encoding/base64"
	"fmt"
	"net"
	"net/netip"
	"os"
	"sync"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun"
)

// fdTun wraps an already-open TUN file (passed from the app) as tun.Device.
type fdTun struct {
	f    *os.File
	mtu  int
	name string
	ev   chan tun.Event
	once sync.Once
}

func newFdTun(f *os.File, mtu int) *fdTun {
	return &fdTun{f: f, mtu: mtu, name: "unitt", ev: make(chan tun.Event, 4)}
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
		if _, err := t.f.Write(b[offset:]); err != nil {
			return 0, err
		}
	}
	return len(bufs), nil
}
func (t *fdTun) MTU() (int, error)         { return t.mtu, nil }
func (t *fdTun) Name() (string, error)    { return t.name, nil }
func (t *fdTun) Events() <-chan tun.Event { return t.ev }
func (t *fdTun) Close() error             { return t.f.Close() }
func (t *fdTun) BatchSize() int           { return 1 }

// relayEndpoint is the single virtual peer: everything goes through dtls.
type relayEndpoint struct{ local, remote netip.Addr }

func (e *relayEndpoint) ClearSrc()           {}
func (e *relayEndpoint) SrcToString() string { return e.local.String() }
func (e *relayEndpoint) DstToString() string { return e.remote.String() }
func (e *relayEndpoint) DstToBytes() []byte {
	b := e.remote.As16()
	return b[:]
}
func (e *relayEndpoint) DstIP() netip.Addr { return e.remote }
func (e *relayEndpoint) SrcIP() netip.Addr { return e.local }

// relayBind routes WireGuard packets through the DTLS connection.
type relayBind struct {
	dtls   net.Conn
	ep     *relayEndpoint
	mu     sync.Mutex
	recvFn []conn.ReceiveFunc
	closed chan struct{}
	once   sync.Once
}

func newRelayBind(dtlsConn net.Conn) *relayBind {
	la, _ := netip.ParseAddr("127.0.0.1")
	ra, _ := netip.ParseAddr("127.0.0.2")
	return &relayBind{dtls: dtlsConn, ep: &relayEndpoint{local: la, remote: ra}, closed: make(chan struct{})}
}

func (b *relayBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	fn := func(packets [][]byte, sizes []int, eps []conn.Endpoint) (int, error) {
		buf := make([]byte, 65536)
		for {
			n, err := b.dtls.Read(buf)
			if err != nil {
				return 0, err
			}
			if n == 1 && buf[0] == 0xFF {
				continue // keepalive pong
			}
			if n == 0 || n > len(packets[0]) {
				continue
			}
			copy(packets[0], buf[:n])
			sizes[0] = n
			eps[0] = b.ep
			select {
			case <-b.closed:
				return 0, net.ErrClosed
			default:
			}
			return 1, nil
		}
	}
	b.mu.Lock()
	b.recvFn = []conn.ReceiveFunc{fn}
	b.mu.Unlock()
	return b.recvFn, port, nil
}

func (b *relayBind) Close() error {
	b.once.Do(func() { close(b.closed) })
	return nil
}

func (b *relayBind) SetMark(mark uint32) error { return nil }

func (b *relayBind) Send(bufs [][]byte, ep conn.Endpoint) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, p := range bufs {
		_ = b.dtls.SetWriteDeadline(time.Now().Add(10 * time.Second))
		if _, err := b.dtls.Write(p); err != nil {
			return err
		}
	}
	return nil
}

func (b *relayBind) ParseEndpoint(s string) (conn.Endpoint, error) { return b.ep, nil }
func (b *relayBind) BatchSize() int                                { return 1 }

// RunDevice brings up an in-core WireGuard device on tunFile and serves it
// until ctx ends. ini is the server-issued config.
func RunDevice(ctx context.Context, dtlsConn net.Conn, tunFile *os.File, ini string, logf func(string, ...any)) error {
	cfg, err := ParseWGConfig(ini)
	if err != nil {
		return err
	}
	mtu := cfg.MTU
	if mtu <= 0 {
		mtu = 1280
	}
	tunDev := newFdTun(tunFile, mtu)
	bind := newRelayBind(dtlsConn)
	logger := device.NewLogger(device.LogLevelSilent, "")
	dev := device.NewDevice(tunDev, bind, logger)
	ipc := fmt.Sprintf("private_key=%s\npublic_key=%s\nallowed_ip=0.0.0.0/0\nendpoint=127.0.0.1:9000\n",
		stringsNoSpace(cfg.PrivateKey), stringsNoSpace(cfg.PeerPublic))
	if err := dev.IpcSet(ipc); err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: up: %w", err)
	}
	if logf != nil {
		logf("wgmode: device up ip=%s", cfg.Address)
	}
	go Keepalive(ctx, dtlsConn)
	<-ctx.Done()
	dev.Close()
	return nil
}

// EncodeWGConf packs the ini for the WGCONF| line.
func EncodeWGConf(ini string) string {
	return base64.StdEncoding.EncodeToString([]byte(ini))
}

func stringsNoSpace(s string) string {
	out := make([]byte, 0, len(s))
	for i := 0; i < len(s); i++ {
		if s[i] != ' ' && s[i] != '\t' && s[i] != '\n' && s[i] != '\r' {
			out = append(out, s[i])
		}
	}
	return string(out)
}
