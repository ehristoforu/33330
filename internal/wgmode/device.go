package wgmode

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"net"
	"os"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
	"golang.org/x/crypto/curve25519"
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
func (t *fdTun) MTU() (int, error)        { return t.mtu, nil }
func (t *fdTun) Name() (string, error)    { return t.name, nil }
func (t *fdTun) Events() <-chan tun.Event { return t.ev }
func (t *fdTun) Close() error             { return t.f.Close() }
func (t *fdTun) BatchSize() int           { return 1 }

// RunDevice brings up an in-core WireGuard device on tunFile and serves it
// until ctx ends. ini is the server-issued config; its Endpoint points at
// local UDP relay, which balances datagrams across the DTLS worker group.
func RunDevice(ctx context.Context, relay *Relay, tunFile *os.File, ini string, logf func(string, ...any)) error {
	cfg, err := ParseWGConfig(ini)
	if err != nil {
		return err
	}
	mtu := cfg.MTU
	if mtu <= 0 {
		mtu = 1280
	}
	return runDevice(ctx, relay, newFdTun(tunFile, mtu), cfg, logf)
}

// runDevice поднимает WG-устройство на произвольном tun.Device (TUN из
// Android или in-memory в тесте).
func runDevice(ctx context.Context, relay *Relay, tunDev tun.Device, cfg WGConfig, logf func(string, ...any)) error {
	relayAddr := relay.Addr()
	tunDev = &logTun{Device: tunDev}
	logger := device.NewLogger(device.LogLevelSilent, "")
	dev := device.NewDevice(tunDev, conn.NewDefaultBind(), logger)
	priv, err := keyToHex(cfg.PrivateKey)
	if err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: private key: %w", err)
	}
	pub, err := keyToHex(cfg.PeerPublic)
	if err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: peer key: %w", err)
	}
	allowed := "allowed_ip=0.0.0.0/0\n"
	if strings.Contains(cfg.Address, ":") || strings.Contains(cfg.AllowedIPs, "::") {
		allowed += "allowed_ip=::/0\n"
	}
	// Параметры AmneziaWG — ключи устройства, они должны идти до public_key,
	// иначе UAPI разбирает их как ключи пира.
	ipc := fmt.Sprintf("private_key=%s\n", priv)
	for k, v := range cfg.Awg {
		ipc += k + "=" + v + "\n"
	}
	ipc += fmt.Sprintf(
		"public_key=%s\n%sendpoint=%s\npersistent_keepalive_interval=%d\n",
		pub, allowed, relayAddr, keepaliveInterval(cfg.Keepalive),
	)
	if err := dev.IpcSet(ipc); err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return fmt.Errorf("wgmode: up: %w", err)
	}
	if logf != nil {
		logf("wgmode: device up ip=%s relay=%s", cfg.Address, relayAddr)
		if len(cfg.Awg) > 0 {
			names := make([]string, 0, len(cfg.Awg))
			for k := range cfg.Awg {
				names = append(names, k)
			}
			sort.Strings(names)
			logf("wgmode: awg params %s", strings.Join(names, ","))
		}
	}
	go deviceStats(ctx, dev)
	<-ctx.Done()
	dev.Close()
	return nil
}

// logTun логирует первые входящие пакеты из туннеля: протокол и адреса
// показывают, что именно возвращает внешний сервер (DNS, TCP, ICMP).
type logTun struct {
	tun.Device
	mu sync.Mutex
	n  int
}

func (l *logTun) Write(bufs [][]byte, offset int) (int, error) {
	l.mu.Lock()
	for _, b := range bufs {
		if l.n >= 5 {
			break
		}
		p := b[offset:]
		if len(p) >= 20 && p[0]>>4 == 4 {
			fmt.Printf("STAGE|wg|in proto=%d %s -> %s len=%d\n",
				p[9], net.IP(p[12:16]), net.IP(p[16:20]), len(p))
			l.n++
		} else if len(p) >= 40 && p[0]>>4 == 6 {
			fmt.Printf("STAGE|wg|in proto=6v6 len=%d\n", len(p))
			l.n++
		}
	}
	l.mu.Unlock()
	return l.Device.Write(bufs, offset)
}

// deviceStats печатает состояние сессии WireGuard, только когда оно меняется.
// По нему видно: handshake прошёл (hs>0) и идёт ли реальный трафик (tx/rx).
func deviceStats(ctx context.Context, dev *device.Device) {
	var last string
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
		st, err := dev.IpcGet()
		if err != nil {
			continue
		}
		var hs, tx, rx string
		for _, line := range strings.Split(st, "\n") {
			k, v, ok := strings.Cut(line, "=")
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
		fmt.Printf("STAGE|wg|dev %s\n", cur)
	}
}

func keepaliveInterval(n int) int {
	if n <= 0 {
		return 25
	}
	return n
}

// keyToHex converts a base64 WireGuard key from the ini into the hex form
// wireguard-go expects in UAPI.
func keyToHex(s string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(stringsNoSpace(s))
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("key must be 32 bytes, got %d", len(raw))
	}
	return hex.EncodeToString(raw), nil
}

// GenerateKeyPair возвращает base64 private/public ключи WireGuard.
func GenerateKeyPair() (string, string, error) {
	priv := make([]byte, 32)
	if _, err := rand.Read(priv); err != nil {
		return "", "", err
	}
	priv[0] &= 248
	priv[31] &= 127
	priv[31] |= 64
	pub, err := curve25519.X25519(priv, curve25519.Basepoint)
	if err != nil {
		return "", "", err
	}
	enc := base64.StdEncoding
	return enc.EncodeToString(priv), enc.EncodeToString(pub), nil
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
