package carrier

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
	"github.com/framecraft/framecraft/internal/provider"
	"github.com/framecraft/framecraft/internal/wrtc"
)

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
	ch, err := dial(ctx, p, opt)
	if err == nil && p.Provider == config.ProviderVKTeams {
		provider.ConfirmTeams()
	}
	return ch, err
}

func dial(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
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

func dialWebRTC(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(p.Server.Port))
	return wrtc.Dial(ctx, host, 20*time.Second)
}

func dialDirect(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(PeerPort(p)))
	transport := strings.ToLower(p.Transport)
	if transport == "tls" && (p.Obfs == "" || p.Obfs == "none" || p.Server.Password == "") {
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
