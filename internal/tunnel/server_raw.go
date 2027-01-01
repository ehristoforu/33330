package tunnel

import (
	"context"
	"fmt"
	"net"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/wire"
)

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

func (s *Server) serveRaw(ctx context.Context, ch carrier.Channel, key string, pkt []byte, sessp **Session) bool {
	sess := *sessp
	if sess == nil {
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
				reason = "device_mismatch"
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
