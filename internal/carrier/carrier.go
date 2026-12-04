// Package carrier connects the Unitt frame layer to a concrete byte channel.
package carrier

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/provider"
	"github.com/unitt/unitt/internal/turn"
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

func dialDirect(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(p.Server.Port))
	transport := strings.ToLower(p.Transport)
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
	return &datagramConn{conn: c}, nil
}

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
	conn net.Conn
	buf  [65536]byte
}

func (s *streamConn) Send(_ context.Context, p []byte) error {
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
	client *turn.Client
	peer   *net.UDPAddr
	wrap   *obfs.Session
	unwrap *obfs.Session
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
	}
	creds, err := reg.Credentials(ctx, inv)
	if err != nil {
		return nil, err
	}
	tc, err := turn.Dial(ctx, creds, turn.Options{Transport: p.Transport})
	if err != nil {
		return nil, err
	}
	if err := tc.Allocate(ctx); err != nil {
		tc.Close()
		return nil, err
	}
	peer := &net.UDPAddr{IP: net.ParseIP(p.Server.Host), Port: p.Server.Port}
	if peer.IP == nil {
		ips, err := net.DefaultResolver.LookupHost(ctx, p.Server.Host)
		if err != nil || len(ips) == 0 {
			tc.Close()
			return nil, fmt.Errorf("carrier: resolve peer: %w", err)
		}
		peer.IP = net.ParseIP(ips[0])
	}
	if err := tc.Bind(ctx, peer); err != nil {
		tc.Close()
		return nil, err
	}
	key := obfs.DeriveKey(p.Server.Password, obfs.SaltUnitt)
	var srtp []byte
	if p.Obfs == obfs.ModeSRTP {
		srtp = obfs.DeriveSRTP(p.Server.Password, obfs.SaltUnitt)
	}
	w, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs)})
	if err != nil {
		tc.Close()
		return nil, err
	}
	// The same key/ssrc is used both ways; the server derives its own SSRC, so
	// direction is distinguished by payload type in the control frame.
	r, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs)})
	if err != nil {
		tc.Close()
		return nil, err
	}
	go func() {
		t := time.NewTicker(10 * time.Second)
		defer t.Stop()
		for range t.C {
			_ = tc.Refresh(context.Background())
		}
	}()
	return &turnChannel{client: tc, peer: peer, wrap: w, unwrap: r}, nil
}

func (t *turnChannel) Send(ctx context.Context, p []byte) error {
	b, err := t.wrap.Wrap(p)
	if err != nil {
		return err
	}
	return t.client.WriteTo(b, t.peer)
}

func (t *turnChannel) Recv(ctx context.Context) ([]byte, error) {
	p, err := t.client.ReadPacket(ctx)
	if err != nil {
		return nil, err
	}
	return t.unwrap.Unwrap(p)
}

func (t *turnChannel) Close() error { return t.client.Close() }

func firstMode(s string) string {
	if s == "" {
		return obfs.ModeChacha
	}
	return s
}
