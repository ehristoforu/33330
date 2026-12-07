// Package tunnel implements the Unitt client session and server handler.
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

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/wire"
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
	IP   string   `json:"ip"`
	DNS  []string `json:"dns"`
	MTU  int      `json:"mtu"`
	Mode string   `json:"mode"`
	// Capabilities — что умеет сервер. Сейчас: "probe".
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
	raw      bool // сторонний (qWDTT) сервер: сырые IP-пакеты без wire-фреймов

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

// SetKeepAlive задаёт интервал keepalive; 0 — прежний qWDTT-рандом 8–16 с.
func (c *Client) SetKeepAlive(d time.Duration) {
	if d > 0 && d < 5*time.Second {
		d = 5 * time.Second
	}
	if d > 60*time.Second {
		d = 60 * time.Second
	}
	c.keepAlive = d
}

// Connect performs AUTH and waits for CONF.
//
// Как в qWDTT: первый пакет — plaintext "GETCONF_RAW:device|password"
// (сторонний raw-сервер разбирает именно текст и иначе молча закрывает
// соединение). Если сервер наш wire-протокол, он тоже отвечает на этот
// запрос (RAWCONF) — режим остаётся сырым. Wire-AUTH досылаем только на
// повторных попытках, как запасной путь.
func (c *Client) Connect(ctx context.Context) error {
	if c.Channel == nil {
		return errors.New("tunnel: no channel")
	}
	auth := fmt.Sprintf("AUTH:%s|%s|unitt/1", c.DeviceID, c.Profile.Server.Password)
	rawHello := fmt.Sprintf("GETCONF_RAW:%s|%s", c.DeviceID, c.Profile.Server.Password)
	if err := c.sendRaw(ctx, []byte(rawHello)); err != nil {
		return err
	}
	// Сырой хендшейк — только если wire молчит (сторонний сервер):
	// иначе наш сервер ответит RAWCONF раньше CONF и будет гонка режимов.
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
	var got int // любых ответов от сервера за время AUTH
	for {
		select {
		case <-authCtx.Done():
			if ctx.Err() != nil {
				return ctx.Err()
			}
			if got == 0 {
				return errors.New("tunnel: auth timeout (server silent — is unitt-server running, port open, password match?)")
			}
			return fmt.Errorf("tunnel: auth timeout (%d stray replies, no CONF/DENIED)", got)
		case <-retryTick.C:
			attempt++
			_ = c.sendControl(authCtx, auth, attempt)
			// Первый тик — через 2с: wire уже должен был ответить.
			_ = c.sendRaw(authCtx, []byte(rawHello))
		case msg := <-recvCh:
			if msg.err != nil {
				if errors.Is(msg.err, context.DeadlineExceeded) && ctx.Err() == nil {
					if got == 0 {
						return errors.New("tunnel: auth timeout (server silent — is unitt-server running, port open, password match?)")
					}
					return fmt.Errorf("tunnel: auth timeout (%d stray replies, no CONF/DENIED)", got)
				}
				return msg.err
			}
			got++
			// Сырые ответы стороннего (qWDTT) сервера — без wire-фрейма.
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
					continue // NOCONF-подобное: сервер IP ещё не назначил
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
				// Авторизуем все воркеры wire-сессией: иначе probe и часть
				// данных уходят на потоки без сессии.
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

// Run pumps packets until ctx is done or an error occurs.
func (c *Client) Run(ctx context.Context, io PacketIO) error {
	errCh := make(chan error, 2)
	go func() {
		errCh <- c.downlink(ctx, io)
	}()
	go func() {
		errCh <- c.uplink(ctx, io)
	}()
	go c.keepalive(ctx)
	select {
	case <-ctx.Done():
		return nil
	case err := <-errCh:
		return err
	}
}

func (c *Client) uplink(ctx context.Context, io PacketIO) error {
	buf := make([]byte, 2048)
	for {
		n, err := io.ReadPacket(buf)
		if err != nil {
			return err
		}
		if n == 0 {
			continue
		}
		if c.raw {
			// Сторонний сервер ждёт сырые IP-пакеты без фреймов.
			if err := c.sendRaw(ctx, buf[:n]); err != nil {
				return err
			}
			continue
		}
		seq := c.seq.Add(1)
		frags, err := wire.Split(seq, wire.TypeData, buf[:n], wire.MaxPayload)
		if err != nil {
			continue
		}
		for _, f := range frags {
			b, err := f.Marshal()
			if err != nil {
				return err
			}
			if err := c.sendRaw(ctx, b); err != nil {
				return err
			}
		}
	}
}

func (c *Client) sendRaw(ctx context.Context, b []byte) error {
	c.writeMu.Lock()
	defer c.writeMu.Unlock()
	return c.Channel.Send(ctx, b)
}

func (c *Client) downlink(ctx context.Context, io PacketIO) error {
	for {
		pkt, err := c.Channel.Recv(ctx)
		if err != nil {
			return err
		}
		if c.raw {
			// Сырой режим: 0xFF — keepalive-pong, "UN" — probe-кадр,
			// остальное — IP-пакеты напрямую в TUN.
			if len(pkt) >= 2 && pkt[0] == wire.Magic0 && pkt[1] == wire.Magic1 {
				if f, err := wire.Parse(pkt); err == nil {
					c.deliverProbe(f)
				}
				continue
			}
			if len(pkt) == 0 || pkt[0] == 0xFF {
				continue
			}
			if len(pkt) >= 20 && pkt[0]>>4 == 4 {
				if _, err := io.WritePacket(pkt); err != nil {
					return err
				}
			}
			continue
		}
		f, err := wire.Parse(pkt)
		if err != nil {
			continue
		}
		switch f.Type {
		case wire.TypeData:
			p, ok := c.asm.Add(f)
			if !ok {
				continue
			}
			if _, err := io.WritePacket(p); err != nil {
				return err
			}
		case wire.TypePing:
			if b, err := (wire.Frame{Type: wire.TypePong, Seq: f.Seq, FragTotal: 1}).Marshal(); err == nil {
				_ = c.sendRaw(ctx, b)
			}
		case wire.TypeProbe, wire.TypeControl:
			c.deliverProbe(f)
		}
	}
}

func (c *Client) keepalive(ctx context.Context) {
	for {
		d := c.keepAlive
		if d <= 0 {
			d = time.Duration(8+randIntn(8)) * time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(d):
		}
		if c.raw {
			// Сырой keepalive qWDTT: 0xFF + 25..44 байта.
			n := 25 + randIntn(20)
			pkt := make([]byte, n)
			for i := range pkt {
				pkt[i] = 0xFF
			}
			if err := c.sendRaw(ctx, pkt); err != nil {
				c.logf("keepalive: %v", err)
			}
			continue
		}
		seq := c.seq.Add(1)
		var payload []byte
		if n := 25 + randIntn(20); n > 0 {
			payload = make([]byte, n)
			randRead(payload)
		}
		if b, err := (wire.Frame{Type: wire.TypePing, Seq: seq, FragTotal: 1, Payload: payload}).Marshal(); err == nil {
			if err := c.sendRaw(ctx, b); err != nil {
				c.logf("keepalive: %v", err)
			}
		}
	}
}

func (c *Client) sendControl(ctx context.Context, s string, seq uint32) error {
	f := wire.Frame{Type: wire.TypeControl, Seq: seq, FragTotal: 1, Payload: []byte(s)}
	b, err := f.Marshal()
	if err != nil {
		return err
	}
	c.writeMu.Lock()
	defer c.writeMu.Unlock()
	return c.Channel.Send(ctx, b)
}
