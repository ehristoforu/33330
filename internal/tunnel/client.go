package tunnel

import (
	"context"
	cryptorand "crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/wire"
)

func randIntn(n int) int {
	if n <= 0 {
		return 0
	}
	var b [1]byte
	if _, err := cryptorand.Read(b[:]); err != nil {
		return 0
	}
	return int(b[0]) % (n + 1)
}

func randRead(b []byte) {
	_, _ = cryptorand.Read(b)
}

type Conf struct {
	IP           string   `json:"ip"`
	DNS          []string `json:"dns"`
	MTU          int      `json:"mtu"`
	Mode         string   `json:"mode"`
	Capabilities []string `json:"capabilities,omitempty"`
}

type PacketIO interface {
	ReadPacket(b []byte) (int, error)
	WritePacket(b []byte) (int, error)
	Close() error
}

type Client struct {
	Profile  config.Profile
	DeviceID string
	Channel  carrier.Channel
	Conf     Conf
	raw      bool

	seq     atomic.Uint32
	asm     *wire.Assembler
	writeMu sync.Mutex
	recvErr atomic.Value
	logf    func(format string, args ...any)

	keepAlive time.Duration
	probeCh   chan string
	probeDown atomic.Int64
}

func (c *Client) SetLogger(f func(string, ...any)) {
	if f != nil {
		c.logf = f
	}
}

func NewClient(p config.Profile, deviceID string) *Client {
	return &Client{
		Profile:  p,
		DeviceID: deviceID,
		asm:      wire.NewAssemblerSize(wire.MaxPayload),
		logf:     log.Printf,
		probeCh:  make(chan string, 32),
	}
}

func (c *Client) SetKeepAlive(d time.Duration) {
	if d > 0 && d < 5*time.Second {
		d = 5 * time.Second
	}
	if d > 60*time.Second {
		d = 60 * time.Second
	}
	c.keepAlive = d
}

func (c *Client) Connect(ctx context.Context) error {
	if c.Channel == nil {
		return errors.New("tunnel: no channel")
	}
	auth := fmt.Sprintf("AUTH:%s|%s|framecraft/1", c.DeviceID, c.Profile.Server.Password)
	rawHello := fmt.Sprintf("GETCONF_RAW:%s|%s", c.DeviceID, c.Profile.Server.Password)
	if err := c.sendRaw(ctx, []byte(rawHello)); err != nil {
		return err
	}
	authCtx, authCancel := context.WithTimeout(ctx, 30*time.Second)
	defer authCancel()

	type recvMsg struct {
		pkt []byte
		err error
	}
	recvCh := make(chan recvMsg, 4)
	go func() {
		for {
			pkt, err := c.Channel.Recv(authCtx)
			select {
			case recvCh <- recvMsg{pkt: pkt, err: err}:
			case <-authCtx.Done():
				return
			}
			if err != nil {
				return
			}
		}
	}()

	retryTick := time.NewTicker(2 * time.Second)
	defer retryTick.Stop()
	var attempt uint32 = 1
	var got int
	for {
		select {
		case <-authCtx.Done():
			if ctx.Err() != nil {
				return ctx.Err()
			}
			if got == 0 {
				return errors.New("tunnel: auth timeout (server silent, port closed or password mismatch)")
			}
			return fmt.Errorf("tunnel: auth timeout (%d stray replies, no CONF/DENIED)", got)
		case <-retryTick.C:
			attempt++
			_ = c.sendControl(authCtx, auth, attempt)
			_ = c.sendRaw(authCtx, []byte(rawHello))
		case msg := <-recvCh:
			if msg.err != nil {
				if errors.Is(msg.err, context.DeadlineExceeded) && ctx.Err() == nil {
					if got == 0 {
						return errors.New("tunnel: auth timeout (server silent, port closed or password mismatch)")
					}
					return fmt.Errorf("tunnel: auth timeout (%d stray replies, no CONF/DENIED)", got)
				}
				return msg.err
			}
			got++
			if s := string(msg.pkt); strings.HasPrefix(s, "RAWCONF:") {
				parts := strings.Split(strings.TrimPrefix(s, "RAWCONF:"), "|")
				if len(parts) != 3 {
					return fmt.Errorf("tunnel: bad RAWCONF: %q", s)
				}
				c.Conf.IP = strings.TrimSpace(parts[0])
				if dns := strings.TrimSpace(parts[1]); dns != "" {
					c.Conf.DNS = strings.Split(dns, ",")
				}
				if mtu, err := strconv.Atoi(strings.TrimSpace(parts[2])); err == nil && mtu > 0 {
					c.Conf.MTU = mtu
				} else {
					c.Conf.MTU = 1280
				}
				if c.Conf.IP == "" {
					continue
				}
				c.raw = true
				if pr, ok := c.Channel.(interface {
					Prime(context.Context, []byte) error
				}); ok {
					_ = pr.Prime(authCtx, []byte(fmt.Sprintf("AUTH:%s|%s", c.DeviceID, c.Profile.Server.Password)))
				}
				c.logf("connected ip=%s mtu=%d (raw)", c.Conf.IP, c.Conf.MTU)
				return nil
			} else if strings.HasPrefix(s, "DENIED:") {
				return fmt.Errorf("tunnel: %s", strings.TrimPrefix(s, "DENIED:"))
			} else if s == "NOCONF" {
				continue
			}
			f, err := wire.Parse(msg.pkt)
			if err != nil || f.Type != wire.TypeControl {
				continue
			}
			s := string(f.Payload)
			switch {
			case strings.HasPrefix(s, "CONF:"):
				if err := json.Unmarshal([]byte(strings.TrimPrefix(s, "CONF:")), &c.Conf); err != nil {
					return fmt.Errorf("tunnel: bad CONF: %w", err)
				}
				if c.Conf.MTU == 0 {
					c.Conf.MTU = 1280
				}
				if pr, ok := c.Channel.(interface {
					Prime(context.Context, []byte) error
				}); ok {
					authFrame, _ := (wire.Frame{
						Type: wire.TypeControl, Seq: c.seq.Add(1), FragTotal: 1,
						Payload: []byte(fmt.Sprintf("AUTH:%s|%s", c.DeviceID, c.Profile.Server.Password)),
					}).Marshal()
					_ = pr.Prime(authCtx, authFrame)
				}
				c.logf("connected ip=%s mtu=%d", c.Conf.IP, c.Conf.MTU)
				return nil
			case strings.HasPrefix(s, "DENIED:"):
				return fmt.Errorf("tunnel: %s", strings.TrimPrefix(s, "DENIED:"))
			}
		}
	}
}
