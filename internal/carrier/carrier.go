// Package carrier connects the Unitt frame layer to a concrete byte channel.
package carrier

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/provider"
	"github.com/unitt/unitt/internal/turn"
	"github.com/unitt/unitt/internal/wrtc"
)

// Channel carries already framed messages.
type Channel interface {
	Send(ctx context.Context, p []byte) error
	Recv(ctx context.Context) ([]byte, error)
	Close() error
}

type Options struct {
	Providers *provider.Registry
	DeviceID  string
}

func Dial(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	p.Defaults()
	switch p.Carrier {
	case "", config.CarrierTurn:
		return dialTURN(ctx, p, opt)
	case config.CarrierWebRTC:
		return dialWebRTC(ctx, p)
	case config.CarrierDirect:
		return dialDirect(ctx, p)
	case config.CarrierS3:
		return dialS3(ctx, p)
	case config.CarrierTelemost, config.CarrierYadocs, config.CarrierBoards,
		config.CarrierMailru, config.CarrierCups, config.CarrierAvito, config.CarrierVolga:
		return dialRoom(ctx, p)
	case config.CarrierOneme:
		return nil, fmt.Errorf("carrier: oneme/MAX WebRTC needs a live MAX call; use provider=max with carrier=turn")
	default:
		return nil, fmt.Errorf("carrier: unknown %q", p.Carrier)
	}
}

// dialWebRTC поднимает DataChannel поверх TCP-сигналинга к серверу.
// Шифрование даёт DTLS-SCTP, пароль проверяется обычным AUTH выше.
func dialWebRTC(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(p.Server.Port))
	return wrtc.Dial(ctx, host, 20*time.Second)
}

func dialDirect(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(PeerPort(p)))
	transport := strings.ToLower(p.Transport)
	if transport == "tls" && (p.Obfs == "" || p.Obfs == "none" || p.Server.Password == "") {
		// Серверного TLS-терминатора нет (и у qWDTT его нет для direct):
		// без obfs+пароля AUTH ушёл бы открытым текстом. Требуем шифрование.
		return nil, errors.New("carrier: transport=tls needs obfs + connection password (or use tcp)")
	}
	if transport == "tcp" || transport == "tls" {
		d := net.Dialer{Timeout: 10 * time.Second}
		c, err := d.DialContext(ctx, "tcp", host)
		if err != nil {
			return nil, err
		}
		return &streamConn{conn: c}, nil
	}
	d := net.Dialer{Timeout: 10 * time.Second}
	c, err := d.DialContext(ctx, "udp", host)
	if err != nil {
		return nil, err
	}
	if p.Obfs != "" && p.Obfs != "none" && p.Server.Password != "" {
		w, r, err := newObfsPair(p)
		if err != nil {
			c.Close()
			return nil, err
		}
		return &obfsDatagramConn{conn: c, wrap: w, unwrap: r}, nil
	}
	return &datagramConn{conn: c}, nil
}

type obfsDatagramConn struct {
	conn   net.Conn
	wrap   *obfs.Session
	unwrap *obfs.Session
}

func (o *obfsDatagramConn) Send(_ context.Context, p []byte) error {
	b, err := o.wrap.Wrap(p)
	if err != nil {
		return err
	}
	_, err = o.conn.Write(b)
	return err
}

func (o *obfsDatagramConn) Recv(ctx context.Context) ([]byte, error) {
	buf := make([]byte, 65536)
	for {
		if dl, ok := ctx.Deadline(); ok {
			_ = o.conn.SetReadDeadline(dl)
		} else {
			_ = o.conn.SetReadDeadline(time.Time{})
		}
		n, err := o.conn.Read(buf)
		if err != nil {
			return nil, err
		}
		out, err := o.unwrap.Unwrap(buf[:n])
		if err != nil {
			if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
				continue
			}
			return nil, err
		}
		return out, nil
	}
}

func (o *obfsDatagramConn) Close() error { return o.conn.Close() }

type datagramConn struct{ conn net.Conn }

func (d *datagramConn) Send(_ context.Context, p []byte) error {
	_, err := d.conn.Write(p)
	return err
}
func (d *datagramConn) Recv(ctx context.Context) ([]byte, error) {
	if dl, ok := ctx.Deadline(); ok {
		_ = d.conn.SetReadDeadline(dl)
	}
	buf := make([]byte, 65536)
	n, err := d.conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}
func (d *datagramConn) Close() error { return d.conn.Close() }

type streamConn struct {
	conn    net.Conn
	writeMu sync.Mutex
	buf     [65536]byte
}

func (s *streamConn) Send(_ context.Context, p []byte) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	var l [2]byte
	l[0], l[1] = byte(len(p)>>8), byte(len(p))
	if _, err := s.conn.Write(l[:]); err != nil {
		return err
	}
	_, err := s.conn.Write(p)
	return err
}
func (s *streamConn) Recv(ctx context.Context) ([]byte, error) {
	if dl, ok := ctx.Deadline(); ok {
		_ = s.conn.SetReadDeadline(dl)
	}
	h := make([]byte, 2)
	if _, err := readFull(s.conn, h); err != nil {
		return nil, err
	}
	n := int(h[0])<<8 | int(h[1])
	if n > len(s.buf) {
		return nil, errors.New("carrier: frame too large")
	}
	if _, err := readFull(s.conn, s.buf[:n]); err != nil {
		return nil, err
	}
	return append([]byte(nil), s.buf[:n]...), nil
}
func (s *streamConn) Close() error { return s.conn.Close() }

func readFull(c net.Conn, b []byte) (int, error) {
	read := 0
	for read < len(b) {
		n, err := c.Read(b[read:])
		read += n
		if err != nil {
			return read, err
		}
	}
	return read, nil
}

type turnChannel struct {
	client    *turn.Client
	peer      *net.UDPAddr
	wrap      *obfs.Session
	unwrap    *obfs.Session
	done      chan struct{}
	closeOnce sync.Once
}

func newObfsPair(p config.Profile) (*obfs.Session, *obfs.Session, error) {
	// Соль из профиля (по умолчанию WDTT) — единый знаменатель со всеми
	// examples (qWDTT/MRTT/CSQTT/turnplus): их серверы знают только свою.
	// Наш сервер принимает все соли, старые клиенты продолжают работать.
	key := obfs.DeriveKey(p.Server.Password, obfs.SaltFor(p.WrapSalt))
	var srtp []byte
	if p.Obfs == obfs.ModeSRTP {
		srtp = obfs.DeriveSRTP(p.Server.Password, obfs.SaltUnitt)
	}
	w, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs)})
	if err != nil {
		return nil, nil, err
	}
	r, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs)})
	if err != nil {
		return nil, nil, err
	}
	return w, r, nil
}

func dialTURN(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	reg := opt.Providers
	if reg == nil {
		reg = provider.NewRegistry()
	}
	prov := p.Provider
	if p.AuthMode == "hashes" && prov == config.ProviderVK {
		prov = config.ProviderVKAnon
	}
	if p.AuthMode == "account" && prov == config.ProviderVKAnon {
		prov = config.ProviderVK
	}
	inv := provider.Invite{
		Raw:       p.Invite,
		Provider:  prov,
		VKToken:   p.VKAccessToken,
		MAXToken:  p.MAXToken,
		MAXGroup:  p.Invite,
		JitsiRoom: p.JitsiRoom,
		DeviceID:  opt.DeviceID,
		TurnURLs:  p.TurnURLs,
		TurnUser:  p.TurnUser,
		TurnPass:  p.TurnPass,
	}
	creds, err := reg.Credentials(ctx, inv)
	if err != nil {
		return nil, err
	}
	peer := &net.UDPAddr{IP: net.ParseIP(p.Server.Host), Port: PeerPort(p)}
	if peer.IP == nil {
		ips, err := net.DefaultResolver.LookupHost(ctx, p.Server.Host)
		if err != nil || len(ips) == 0 {
			return nil, fmt.Errorf("carrier: resolve peer: %w", err)
		}
		peer.IP = net.ParseIP(ips[0])
	}
	if len(creds.URLs) == 0 {
		return nil, errors.New("turn: no urls")
	}
	// Как в qWDTT: если UDP до TURN-relay душится оператором, пробуем TCP.
	// Примеры прямо отмечают Ростелеком, где UDP не идёт, а TCP проходит.
	transports := []string{p.Transport}
	if t := strings.ToLower(strings.TrimSpace(p.Transport)); t == "" || t == "udp" {
		transports = append(transports, "tcp")
	}
	var tc *turn.Client
	var lastErr error
	for _, tr := range transports {
		for _, rawURL := range creds.URLs {
			single := creds
			single.URLs = []string{rawURL}
			c, err := turn.Dial(ctx, single, turn.Options{Transport: tr})
			if err != nil {
				lastErr = err
				continue
			}
			if err := c.Allocate(ctx); err != nil {
				c.Close()
				lastErr = err
				// Протухшие креды из кэша — сбросить, чтобы повтор взял свежие.
				if isAuthFailure(err) {
					provider.VKInvalidate(inv)
				}
				continue
			}
			if err := c.Bind(ctx, peer); err != nil {
				c.Close()
				lastErr = err
				continue
			}
			tc = c
			break
		}
		if tc != nil {
			break
		}
	}
	if tc == nil {
		if lastErr == nil {
			lastErr = errors.New("turn: all endpoints failed")
		}
		return nil, lastErr
	}
	w, r, err := newObfsPair(p)
	if err != nil {
		tc.Close()
		return nil, err
	}
	done := make(chan struct{})
	go func() {
		t := time.NewTicker(60 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-done:
				return
			case <-t.C:
				rCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
				_ = tc.Refresh(rCtx)
				cancel()
			}
		}
	}()
	return &turnChannel{client: tc, peer: peer, wrap: w, unwrap: r, done: done}, nil
}

func (t *turnChannel) Send(ctx context.Context, p []byte) error {
	b, err := t.wrap.Wrap(p)
	if err != nil {
		return err
	}
	return t.client.WriteTo(b, t.peer)
}

func (t *turnChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		p, err := t.client.ReadPacket(ctx)
		if err != nil {
			return nil, err
		}
		out, err := t.unwrap.Unwrap(p)
		if err != nil {
			if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
				continue
			}
			return nil, err
		}
		return out, nil
	}
}

func (t *turnChannel) Close() error {
	t.closeOnce.Do(func() {
		if t.done != nil {
			close(t.done)
		}
	})
	return t.client.Close()
}

// peerPort — порт пира: для сырого режима и direct берём rawPort, если задан
// (у qWDTT raw живёт на отдельном порту, по умолчанию 56003), иначе основной.
// PeerPort is exported for logging/diagnostics.
func PeerPort(p config.Profile) int {
	if p.Server.RawPort != 0 && (p.Mode == config.ModeRaw || p.Carrier == config.CarrierDirect) {
		return p.Server.RawPort
	}
	return p.Server.Port
}

func firstMode(s string) string {
	if s == "" {
		return obfs.ModeChacha
	}
	return s
}

func isAuthFailure(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "401") || strings.Contains(s, "unauthorized")
}
