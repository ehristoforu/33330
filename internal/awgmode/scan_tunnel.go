package awgmode

import (
	"context"
	"fmt"
	"strconv"
	"strings"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
)

type ScanTunnel struct {
	dev     *device.Device
	peerHex string
}

func NewScanTunnel(cfg Config) (*ScanTunnel, error) {
	if err := cfg.Validate(); err != nil {
		return nil, err
	}
	raw, err := scanBaseUAPI(cfg)
	if err != nil {
		return nil, err
	}
	peerHex, err := keyToHex(cfg.PeerPublicKey)
	if err != nil {
		return nil, err
	}
	tunDev := newScanTun()
	bind := newReservedBind(cfg)
	dev := device.NewDevice(tunDev, bind, device.NewLogger(device.LogLevelError, ""))
	if err := dev.IpcSet(raw); err != nil {
		dev.Close()
		return nil, fmt.Errorf("awg scan ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, fmt.Errorf("awg scan up: %w", err)
	}
	return &ScanTunnel{dev: dev, peerHex: peerHex}, nil
}

func (t *ScanTunnel) Handshake(ctx context.Context, endpoint string, timeout time.Duration) (time.Duration, bool) {
	endpoint = strings.TrimSpace(endpoint)
	if endpoint == "" {
		return 0, false
	}
	started := time.Now()
	uapi := "replace_peers=true\n" +
		"public_key=" + t.peerHex + "\n" +
		"endpoint=" + endpoint + "\n" +
		"allowed_ip=0.0.0.0/0\n" +
		"allowed_ip=::/0\n" +
		"persistent_keepalive_interval=25\n"
	if err := t.dev.IpcSet(uapi); err != nil {
		return 0, false
	}
	deadline := started.Add(timeout)
	wait := 2 * time.Millisecond
	for {
		if ctx.Err() != nil {
			return 0, false
		}
		if conf, err := t.dev.IpcGet(); err == nil && handshakeSeen(conf) {
			return time.Since(started), true
		}
		if !time.Now().Before(deadline) {
			return 0, false
		}
		timer := time.NewTimer(wait)
		select {
		case <-ctx.Done():
			timer.Stop()
			return 0, false
		case <-timer.C:
		}
		if wait < 50*time.Millisecond {
			wait *= 2
		}
	}
}

func (t *ScanTunnel) Close() {
	if t != nil && t.dev != nil {
		t.dev.Close()
	}
}

func newScanTun() *probeTun {
	p := &probeTun{
		packets: make(chan []byte, 4),
		events:  make(chan tun.Event, 2),
		closed:  make(chan struct{}),
	}
	p.events <- tun.EventUp
	return p
}

func scanBaseUAPI(c Config) (string, error) {
	priv, err := keyToHex(c.PrivateKey)
	if err != nil {
		return "", err
	}
	var b strings.Builder
	write := func(k, v string) {
		if v == "" {
			return
		}
		b.WriteString(k)
		b.WriteByte('=')
		b.WriteString(v)
		b.WriteByte('\n')
	}
	write("private_key", priv)
	write("listen_port", "0")
	write("rekey_timeout", strings.TrimSpace(c.Awg.RekeyTimeout))
	write("rekey_after_time", strings.TrimSpace(c.Awg.RekeyAfterTime))
	write("max_handshake_attempts", strings.TrimSpace(c.Awg.MaxHandshakeAttempts))
	write("keepalive_timeout", strings.TrimSpace(c.Awg.KeepaliveTimeout))
	write("reject_after_time", strings.TrimSpace(c.Awg.RejectAfterTime))
	write("content_padding_addition", strings.TrimSpace(c.Awg.ContentPaddingAddition))
	if c.Awg.RandomTrailers {
		write("random_trailers", "true")
	}
	if c.Awg.DisableCookies {
		write("disable_cookies", "true")
	}
	if !c.AwgStealth && c.Awg.Jc > 0 {
		write("jc", strconv.Itoa(c.Awg.Jc))
		write("jmin", strconv.Itoa(c.Awg.Jmin))
		write("jmax", strconv.Itoa(c.Awg.Jmax))
	}
	for _, pair := range []struct {
		key string
		val int
	}{
		{"s1", c.Awg.S1}, {"s2", c.Awg.S2}, {"s3", c.Awg.S3}, {"s4", c.Awg.S4},
	} {
		if pair.val > 0 {
			write(pair.key, strconv.Itoa(pair.val))
		}
	}
	for _, pair := range []struct {
		key string
		val uint32
	}{
		{"h1", c.Awg.H1}, {"h2", c.Awg.H2}, {"h3", c.Awg.H3}, {"h4", c.Awg.H4},
	} {
		if pair.val > 0 {
			write(pair.key, strconv.FormatUint(uint64(pair.val), 10))
		}
	}
	if !c.AwgStealth {
		for i, v := range []string{c.Awg.I1, c.Awg.I2, c.Awg.I3, c.Awg.I4, c.Awg.I5} {
			if strings.TrimSpace(v) != "" {
				write("i"+strconv.Itoa(i+1), strings.TrimSpace(v))
			}
		}
	}
	return b.String(), nil
}
