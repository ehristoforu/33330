package tunnel

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/wire"
)

// Store is implemented by the server access database.
type Store interface {
	Authenticate(password, deviceID string) (*config.Access, *config.Device, error)
	AssignDevice(access *config.Access, deviceID, hintIP string) (*config.Device, error)
	Touch(accessID, deviceID string, up, down int64)
}

type Server struct {
	Tun    PacketIO
	MTU    int
	DNS    []string
	Store  Store
	Debug  bool
	Subnet *net.IPNet

	mu       sync.RWMutex
	sessions map[string]*Session
	byIP     map[string]*Session
	started  atomic.Bool
	logf     func(string, ...any)
}

type Session struct {
	key      string
	deviceID string
	accessID string
	ip       net.IP
	ch       carrier.Channel
	asm      *wire.Assembler
	out      chan []byte
	raw      bool // qWDTT-совместимость: сырые IP-пакеты без wire-фреймов
	last     atomic.Int64
	closed   chan struct{}
	once     sync.Once
	srv      *Server

	probeMu   sync.Mutex
	probeUp   *probeUpload
	probeBusy atomic.Bool
}

func NewServer(tun PacketIO, st Store, dns []string, mtu int, subnet *net.IPNet) *Server {
	if mtu == 0 {
		mtu = 1280
	}
	return &Server{
		Tun:      tun,
		MTU:      mtu,
		DNS:      dns,
		Store:    st,
		Subnet:   subnet,
		sessions: make(map[string]*Session),
		byIP:     make(map[string]*Session),
		logf:     log.Printf,
	}
}

// Start launches the downlink reader from the TUN device.
func (s *Server) Start(ctx context.Context) {
	if s.started.Swap(true) {
		return
	}
	go s.downlink(ctx)
	go s.janitor(ctx)
}

func (s *Server) downlink(ctx context.Context) {
	buf := make([]byte, 2048)
	for {
		n, err := s.Tun.ReadPacket(buf)
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			s.logf("tun read: %v", err)
			time.Sleep(100 * time.Millisecond)
			continue
		}
		if n < 20 || buf[0]>>4 != 4 {
			continue
		}
		dst := net.IP(buf[16:20]).String()
		s.mu.RLock()
		sess := s.byIP[dst]
		s.mu.RUnlock()
		if sess == nil {
			continue
		}
		if sess.raw {
			// Сырой клиент: без wire-фрагментации.
			b := append([]byte(nil), buf[:n]...)
			select {
			case sess.out <- b:
			default:
			}
			continue
		}
		seq := atomic.AddUint32(&sessSeq, 1)
		frags, err := wire.Split(seq, wire.TypeData, buf[:n], wire.MaxPayload)
		if err != nil {
			continue
		}
		for _, f := range frags {
			b, err := f.Marshal()
			if err != nil {
				continue
			}
			select {
			case sess.out <- b:
			default:
				// Slow client: drop rather than block the whole TUN loop.
			}
		}
	}
}

var sessSeq uint32

func (s *Server) janitor(ctx context.Context) {
	t := time.NewTicker(30 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			now := time.Now().Unix()
			s.mu.RLock()
			var dead []*Session
			for _, sess := range s.sessions {
				if now-sess.last.Load() > 90 {
					dead = append(dead, sess)
				}
			}
			s.mu.RUnlock()
			for _, sess := range dead {
				sess.Close()
			}
		}
	}
}

// Serve handles one carrier channel. key must identify the peer for logging
// and for replacing a stale session.
func (s *Server) Serve(ctx context.Context, ch carrier.Channel, key string) error {
	defer ch.Close()
	asm := wire.NewAssemblerSize(wire.MaxPayload)
	var sess *Session
	for {
		pkt, err := ch.Recv(ctx)
		if err != nil {
			if sess != nil {
				sess.Close()
			}
			return err
		}
		f, err := wire.Parse(pkt)
		if err != nil {
			// Не wire-фрейм — возможно сырой qWDTT-клиент.
			if qdone := s.serveRaw(ctx, ch, key, pkt, &sess); qdone {
				if sess != nil {
					sess.Close()
				}
				return nil
			}
			continue
		}
		if f.Type == wire.TypeProbe {
			if sess == nil {
				sess = s.sessionByKey(key)
			}
			if sess != nil {
				sess.last.Store(time.Now().Unix())
				s.handleProbeBulk(sess, f)
			}
			continue
		}
		if f.Type == wire.TypePing {
			if sess == nil {
				sess = s.sessionByKey(key)
			}
			if sess != nil {
				sess.last.Store(time.Now().Unix())
				if b, merr := (wire.Frame{Type: wire.TypePong, Seq: f.Seq, FragTotal: 1}).Marshal(); merr == nil {
					select {
					case sess.out <- b:
					default:
					}
				}
			}
			continue
		}
		if f.Type == wire.TypeControl {
			msg := string(f.Payload)
			if sess == nil {
				sess = s.sessionByKey(key)
			}
			switch {
			case strings.HasPrefix(msg, "AUTH:"):
				parts := strings.SplitN(strings.TrimPrefix(msg, "AUTH:"), "|", 3)
				if len(parts) < 2 {
					_ = sendControl(ctx, ch, "DENIED:bad_auth", f.Seq)
					return errors.New("bad auth")
				}
				deviceID, password := parts[0], parts[1]
				acc, dev, err := s.Store.Authenticate(password, deviceID)
				if err != nil {
					_ = sendControl(ctx, ch, "DENIED:"+authReason(err), f.Seq)
					return err
				}
				dev, err = s.Store.AssignDevice(acc, deviceID, "")
				if err != nil {
					_ = sendControl(ctx, ch, "DENIED:"+authReason(err), f.Seq)
					return err
				}
				ip := net.ParseIP(dev.IP)
				if ip == nil {
					_ = sendControl(ctx, ch, "DENIED:no_ip", f.Seq)
					return errors.New("no ip")
				}
				conf, _ := json.Marshal(Conf{IP: dev.IP, DNS: s.DNS, MTU: s.MTU, Mode: "raw", Capabilities: []string{"probe"}})
				if err := sendControl(ctx, ch, "CONF:"+string(conf), f.Seq); err != nil {
					return err
				}
				if sess != nil {
					// Re-authentication on same peer key: replace old session without closing ch.
					s.mu.Lock()
					if s.sessions[key] == sess {
						delete(s.sessions, key)
					}
					if s.byIP[sess.ip.String()] == sess {
						delete(s.byIP, sess.ip.String())
					}
					s.mu.Unlock()
					sess.stopOnly()
				}
				sess = &Session{
					key: key, deviceID: deviceID, accessID: acc.ID, ip: ip, ch: ch,
					asm: asm, out: make(chan []byte, 1024), closed: make(chan struct{}), srv: s,
				}
				sess.last.Store(time.Now().Unix())
				s.mu.Lock()
				old := s.sessions[key]
				s.sessions[key] = sess
				s.byIP[dev.IP] = sess
				s.mu.Unlock()
				if old != nil && old != sess {
					// Не Close: общий carrier-канал принадлежит новому Serve.
					old.stopOnly()
				}
				go sess.writer()
			case sess != nil && strings.HasPrefix(msg, "PROBE|"):
				sess.last.Store(time.Now().Unix())
				s.handleProbeControl(sess, f.Seq, msg)
			case sess != nil && strings.HasPrefix(msg, "PING"):
				sess.last.Store(time.Now().Unix())
				if b, merr := (wire.Frame{Type: wire.TypeControl, Seq: f.Seq, FragTotal: 1, Payload: []byte("PONG")}).Marshal(); merr == nil {
					select {
					case sess.out <- b:
					default:
					}
				}
			case sess != nil && strings.HasPrefix(msg, "DISCONNECT:"):
				sess.Close()
				return nil
			}
			continue
		}
		if sess == nil {
			continue
		}
		sess.last.Store(time.Now().Unix())
		if f.Type != wire.TypeData {
			continue
		}
		payload, ok := asm.Add(f)
		if !ok {
			continue
		}
		if len(payload) < 20 || payload[0]>>4 != 4 {
			continue
		}
		if _, err := s.Tun.WritePacket(payload); err != nil {
			s.logf("tun write: %v", err)
		}
		s.Store.Touch(sess.accessID, sess.deviceID, int64(len(payload)), 0)
	}
}

func (s *Session) writer() {
	for {
		select {
		case <-s.closed:
			return
		case b := <-s.out:
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
			err := s.ch.Send(ctx, b)
			cancel()
			if err != nil {
				s.Close()
				return
			}
			if len(b) > wire.HeaderLen {
				s.srv.Store.Touch(s.accessID, s.deviceID, 0, int64(len(b)-wire.HeaderLen))
			}
		}
	}
}

func (s *Session) stopOnly() {
	s.once.Do(func() {
		close(s.closed)
	})
}

func (s *Session) Close() {
	s.once.Do(func() {
		close(s.closed)
		s.srv.mu.Lock()
		if s.srv.sessions[s.key] == s {
			delete(s.srv.sessions, s.key)
		}
		if s.srv.byIP[s.ip.String()] == s {
			delete(s.srv.byIP, s.ip.String())
		}
		s.srv.mu.Unlock()
		_ = s.ch.Close()
	})
}

// serveRaw принимает сырой протокол qWDTT: GETCONF_RAW / AUTH / keepalive 0xFF /
// сырые IPv4-пакеты. Возвращает true, если канал надо закрыть (DISCONNECT).
func (s *Server) serveRaw(ctx context.Context, ch carrier.Channel, key string, pkt []byte, sessp **Session) bool {
	sess := *sessp
	if sess == nil {
		// Сессию могли зарегистрировать на предыдущем пакете — Serve держит
		// свою локальную переменную, поэтому ищем по ключу канала.
		s.mu.RLock()
		sess = s.sessions[key]
		s.mu.RUnlock()
		*sessp = sess
	}
	msg := string(pkt)
	switch {
	case strings.HasPrefix(msg, "GETCONF_RAW:"), strings.HasPrefix(msg, "AUTH:") && isBareAuth(msg):
		var deviceID, password string
		reply := strings.HasPrefix(msg, "GETCONF_RAW:")
		rest := msg
		if reply {
			rest = strings.TrimPrefix(msg, "GETCONF_RAW:")
		} else {
			rest = strings.TrimPrefix(msg, "AUTH:")
		}
		parts := strings.Split(strings.TrimSpace(rest), "|")
		if len(parts) > 0 {
			deviceID = parts[0]
		}
		if len(parts) > 1 {
			password = parts[1]
		}
		acc, dev, err := s.Store.Authenticate(password, deviceID)
		if err != nil {
			reason := authReason(err)
			if reason == "device_limit" {
				reason = "device_mismatch" // диалект qWDTT
			}
			_ = ch.Send(ctx, []byte("DENIED:"+reason))
			return true
		}
		dev, err = s.Store.AssignDevice(acc, deviceID, "")
		if err != nil {
			_ = ch.Send(ctx, []byte("DENIED:"+authReason(err)))
			return true
		}
		ip := net.ParseIP(dev.IP)
		if ip == nil {
			_ = ch.Send(ctx, []byte("DENIED:no_ip"))
			return true
		}
		if reply {
			dns := strings.Join(s.DNS, ",")
			_ = ch.Send(ctx, []byte(fmt.Sprintf("RAWCONF:%s|%s|%d", dev.IP, dns, s.MTU)))
		}
		sess = s.registerRaw(key, ch, deviceID, acc.ID, ip)
		*sessp = sess
		return false
	case strings.HasPrefix(msg, "DISCONNECT_RAW:"), msg == "DISCONNECT:":
		return true
	}
	if len(pkt) == 0 {
		return false
	}
	if pkt[0] == 0xFF {
		// Сырой keepalive: отвечаем однобайтовым pong, как qWDTT.
		if sess != nil {
			sess.last.Store(time.Now().Unix())
		}
		_ = ch.Send(ctx, []byte{0xFF})
		return false
	}
	if sess == nil || !sess.raw {
		return false
	}
	if len(pkt) < 20 || pkt[0]>>4 != 4 {
		return false
	}
	if !net.IP(pkt[12:16]).Equal(sess.ip) {
		return false
	}
	sess.last.Store(time.Now().Unix())
	if _, err := s.Tun.WritePacket(pkt); err != nil {
		s.logf("tun write: %v", err)
	}
	s.Store.Touch(sess.accessID, sess.deviceID, int64(len(pkt)), 0)
	return false
}

// isBareAuth отличает сырой qWDTT AUTH:dev|pass от прочего мусора:
// ровно 2 части без нашего суффикса.
func isBareAuth(msg string) bool {
	rest := strings.TrimPrefix(msg, "AUTH:")
	parts := strings.Split(rest, "|")
	return len(parts) == 2
}

func (s *Server) registerRaw(key string, ch carrier.Channel, deviceID, accessID string, ip net.IP) *Session {
	sess := &Session{
		key: key, deviceID: deviceID, accessID: accessID, ip: ip, ch: ch,
		asm: wire.NewAssemblerSize(wire.MaxPayload), raw: true,
		out: make(chan []byte, 1024), closed: make(chan struct{}), srv: s,
	}
	sess.last.Store(time.Now().Unix())
	s.mu.Lock()
	old := s.sessions[key]
	s.sessions[key] = sess
	s.byIP[ip.String()] = sess
	s.mu.Unlock()
	if old != nil {
		// Close() берёт s.mu и закрывает общий канал — только stopOnly.
		old.stopOnly()
	}
	go sess.writer()
	return sess
}

func (s *Server) sessionByKey(key string) *Session {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.sessions[key]
}

func sendControl(ctx context.Context, ch carrier.Channel, msg string, seq uint32) error {
	f := wire.Frame{Type: wire.TypeControl, Seq: seq, FragTotal: 1, Payload: []byte(msg)}
	b, err := f.Marshal()
	if err != nil {
		return err
	}
	return ch.Send(ctx, b)
}

func authReason(err error) string {
	msg := err.Error()
	switch {
	case strings.Contains(msg, "password"):
		return "wrong_password"
	case strings.Contains(msg, "expired"):
		return "expired"
	case strings.Contains(msg, "device"):
		return "device_limit"
	case strings.Contains(msg, "disabled"), strings.Contains(msg, "deactivated"):
		return "deactivated"
	default:
		return "denied"
	}
}

// PacketIO helper for tests/desktop.
type MemoryTun struct {
	In  chan []byte
	Out chan []byte
}

func NewMemoryTun() *MemoryTun {
	return &MemoryTun{In: make(chan []byte, 256), Out: make(chan []byte, 256)}
}
func (m *MemoryTun) ReadPacket(b []byte) (int, error) {
	p := <-m.In
	return copy(b, p), nil
}
func (m *MemoryTun) WritePacket(b []byte) (int, error) {
	p := append([]byte(nil), b...)
	select {
	case m.Out <- p:
		return len(p), nil
	default:
		return len(p), nil
	}
}
func (m *MemoryTun) Close() error { return nil }

var _ = binary.BigEndian
var _ = fmt.Sprintf
