package server

import (
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"net"
	"net/netip"
	"os"
	"sync"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun"

	"github.com/unitt/unitt/internal/tunnel"
)

// wgServer поднимает userspace WireGuard, чьи пакеты приходят из DTLS-сессий
// (bind ниже), а не из сетевого сокета — как в qWDTT.
type wgServer struct {
	dev       *device.Device
	tun       *tunnel.LinuxTun
	bind      *dtlsBind
	subnet    string
	mtu       int
	pubB64    string
	mu        sync.Mutex
	deviceIPs map[string]string
	nextHost  int
}

func NewWGServer(tunName, subnet string, mtu int) (*wgServer, error) {
	if mtu <= 0 {
		mtu = 1280
	}
	priv, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	privB := priv.Bytes()
	pubB := priv.PublicKey().Bytes()

	lt, err := tunnel.OpenTun(tunName)
	if err != nil {
		return nil, err
	}
	b := newDTLSBind()
	adapter := &tunAdapter{file: lt.File(), name: tunName, mtu: mtu, events: make(chan tun.Event, 4)}
	dev := device.NewDevice(adapter, b, device.NewLogger(device.LogLevelError, "wg: "))
	ipc := fmt.Sprintf("private_key=%s\nlisten_port=0\n", hex.EncodeToString(privB))
	if err := dev.IpcSet(ipc); err != nil {
		dev.Close()
		lt.Close()
		return nil, err
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		lt.Close()
		return nil, err
	}
	return &wgServer{
		dev: dev, tun: lt, bind: b, subnet: subnet, mtu: mtu,
		pubB64:    base64.StdEncoding.EncodeToString(pubB),
		deviceIPs: map[string]string{}, nextHost: 2,
	}, nil
}

func (w *wgServer) Close() {
	w.dev.Close()
	w.tun.Close()
}

// ConfigurePeer создаёт ключ и WG-конфиг для устройства и отдаёт клиентский ini.
func (w *wgServer) ConfigurePeer(deviceID, dns string) (string, error) {
	w.mu.Lock()
	ip := w.deviceIPs[deviceID]
	if ip == "" {
		ip = w.allocIP()
		w.deviceIPs[deviceID] = ip
	}
	w.mu.Unlock()

	clientKey, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return "", err
	}
	ipc := fmt.Sprintf("public_key=%s\nallowed_ip=%s/32\n", hex.EncodeToString(clientKey.PublicKey().Bytes()), ip)
	if err := w.dev.IpcSet(ipc); err != nil {
		return "", err
	}
	ini := fmt.Sprintf(
		"[Interface]\nPrivateKey = %s\nAddress = %s/32\nDNS = %s\nMTU = %d\n\n"+
			"[Peer]\nPublicKey = %s\nAllowedIPs = 0.0.0.0/0\nPersistentKeepalive = 15\n",
		base64.StdEncoding.EncodeToString(clientKey.Bytes()), ip, dns, w.mtu, w.pubB64,
	)
	return ini, nil
}

func (w *wgServer) allocIP() string {
	_, ipnet, err := net.ParseCIDR(w.subnet)
	if err != nil {
		return "10.78.0.2"
	}
	base := ipnet.IP.To4()
	if base == nil {
		return "10.78.0.2"
	}
	n := w.nextHost
	w.nextHost++
	if w.nextHost > 65533 {
		w.nextHost = 2
	}
	return net.IPv4(base[0], base[1], byte(n/256), byte(n%256)).String()
}

func (w *wgServer) Attach(c net.Conn, id string) conn.Endpoint {
	return &dtlsEndpoint{c: c, id: id}
}

type tunAdapter struct {
	file   *os.File
	name   string
	mtu    int
	events chan tun.Event
	once   sync.Once
}

func (t *tunAdapter) File() *os.File { return t.file }

func (t *tunAdapter) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	n, err := t.file.Read(bufs[0][offset:])
	if err != nil {
		return 0, err
	}
	sizes[0] = n
	return 1, nil
}

func (t *tunAdapter) Write(bufs [][]byte, offset int) (int, error) {
	var done int
	for _, b := range bufs {
		if _, err := t.file.Write(b[offset:]); err != nil {
			return done, err
		}
		done++
	}
	return done, nil
}

func (t *tunAdapter) MTU() (int, error)        { return t.mtu, nil }
func (t *tunAdapter) Name() (string, error)    { return t.name, nil }
func (t *tunAdapter) Events() <-chan tun.Event { return t.events }
func (t *tunAdapter) BatchSize() int           { return 1 }
func (t *tunAdapter) Close() error {
	t.once.Do(func() { close(t.events) })
	return nil
}

// dtlsBind реализует conn.Bind поверх DTLS-сессий.
type dtlsBind struct {
	in     chan inPacket
	closed chan struct{}
	once   sync.Once
}

type inPacket struct {
	data []byte
	ep   conn.Endpoint
}

func newDTLSBind() *dtlsBind {
	return &dtlsBind{in: make(chan inPacket, 256), closed: make(chan struct{})}
}

func (b *dtlsBind) Open(uint16) ([]conn.ReceiveFunc, uint16, error) {
	return []conn.ReceiveFunc{func(packets [][]byte, sizes []int, eps []conn.Endpoint) (int, error) {
		select {
		case p := <-b.in:
			sizes[0] = copy(packets[0], p.data)
			eps[0] = p.ep
			return 1, nil
		case <-b.closed:
			return 0, net.ErrClosed
		}
	}}, 0, nil
}

func (b *dtlsBind) Close() error {
	b.once.Do(func() { close(b.closed) })
	return nil
}

func (b *dtlsBind) SetMark(uint32) error { return nil }

func (b *dtlsBind) Send(bufs [][]byte, ep conn.Endpoint) error {
	e, ok := ep.(*dtlsEndpoint)
	if !ok || e.c == nil {
		return conn.ErrWrongEndpointType
	}
	for _, buf := range bufs {
		if _, err := e.c.Write(buf); err != nil {
			return err
		}
	}
	return nil
}

func (b *dtlsBind) ParseEndpoint(s string) (conn.Endpoint, error) {
	return &dtlsEndpoint{id: s}, nil
}

func (b *dtlsBind) BatchSize() int { return 1 }

func (b *dtlsBind) deliver(data []byte, ep conn.Endpoint) {
	select {
	case b.in <- inPacket{data: data, ep: ep}:
	case <-b.closed:
	}
}

type dtlsEndpoint struct {
	c  net.Conn
	id string
}

func (e *dtlsEndpoint) ClearSrc()           {}
func (e *dtlsEndpoint) SrcToString() string { return e.id }
func (e *dtlsEndpoint) DstToString() string { return e.id }
func (e *dtlsEndpoint) DstToBytes() []byte  { return []byte(e.id) }
func (e *dtlsEndpoint) DstIP() netip.Addr   { return netip.Addr{} }
func (e *dtlsEndpoint) SrcIP() netip.Addr   { return netip.Addr{} }
