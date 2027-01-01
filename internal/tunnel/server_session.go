package tunnel

import (
	"context"
	"encoding/json"
	"errors"
	"net"
	"strings"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/wire"
)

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
