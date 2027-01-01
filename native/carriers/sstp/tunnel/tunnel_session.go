package tunnel

import (
	"context"
	"errors"
	"fmt"
	"time"

	"swiftsstp/internal/mschap"
	ppp "swiftsstp/internal/ppp"
	"swiftsstp/internal/sstp"
	"swiftsstp/internal/sstp/wire"
)

// ---- session plumbing ----

func (s *Session) OnState(fn func(State, error)) { s.onState = fn }

func (s *Session) establishError() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closeErr != nil {
		return s.closeErr
	}
	return errors.New("tunnel: establishment aborted")
}

// Result returns the negotiated configuration.
func (s *Session) Result() Result { return s.result }

// ReadIP blocks until the next inner IP packet arrives, copying it into buf
// and returning its length, or an error once the session is closed. buf must
// be at least 65535 bytes.
func (s *Session) ReadIP(buf []byte) (int, error) {
	select {
	case pkt, ok := <-s.inbound:
		if !ok {
			return 0, s.err()
		}
		n := copy(buf, pkt)
		return n, nil
	case <-s.done:
		// drain what's queued before reporting closure
		select {
		case pkt := <-s.inbound:
			return copy(buf, pkt), nil
		default:
			return 0, s.err()
		}
	}
}

// WriteIP sends one inner IP packet into the tunnel.
func (s *Session) WriteIP(pkt []byte) error {
	select {
	case <-s.done:
		return s.err()
	default:
	}
	frame := ppp.EncapsulateIP(pkt)
	wirePkt, err := wire.EncodeData(frame)
	if err != nil {
		return err
	}
	if err := s.writePacket(wirePkt); err != nil {
		s.Close()
		return err
	}
	s.up.Add(uint64(len(pkt)))
	return nil
}

// Counters returns cumulative inner bytes since the session came up.
func (s *Session) Counters() (up, down uint64) { return s.up.Load(), s.down.Load() }

// Wait blocks until the session ends and returns the close cause.
func (s *Session) Wait() error {
	<-s.done
	return s.err()
}

// Close tears the session down; subsequent Wait returns the close cause.
func (s *Session) Close() error {
	s.closeOnce.Do(func() {
		if s.tlsConn != nil {
			// Bound disconnect even when another writer is blocked on a dead peer.
			_ = s.tlsConn.SetWriteDeadline(time.Now().Add(500 * time.Millisecond))
			statusVal := []byte{0x00, 0x00, 0x00, 0x00}
			attrs := []wire.Attribute{{ID: wire.AttrStatusInfo, Value: statusVal}}
			if pkt, err := wire.EncodeControl(wire.MsgCallDisconnect, attrs); err == nil {
				_ = s.writePacket(pkt)
			}
		}
		close(s.done)
		if s.tlsConn != nil {
			_ = s.tlsConn.Close()
		}
		if s.onState != nil {
			s.onState(StateClosed, s.err())
		}
	})
	return s.err()
}

func (s *Session) err() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closeErr != nil {
		return s.closeErr
	}
	return errors.New("tunnel: closed")
}

func (s *Session) fail(err error) {
	s.mu.Lock()
	if s.closeErr == nil {
		s.closeErr = err
	}
	s.mu.Unlock()
	_ = s.Close()
}

func (s *Session) writePacket(pkt []byte) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	if s.tlsConn == nil {
		// A session that owns no connection (NewStubSession) has nothing to
		// write to; report it rather than panicking on the nil conn.
		return errors.New("tunnel: not connected")
	}
	_ = s.tlsConn.SetWriteDeadline(time.Now().Add(30 * time.Second))
	_, err := s.tlsConn.Write(pkt)
	return err
}

// ppp.Transport — one framed PPP packet into an SSTP data packet.
func (s *Session) SendPPP(frame []byte) error {
	pkt, err := wire.EncodeData(frame)
	if err != nil {
		return err
	}
	return s.writePacket(pkt)
}

// ppp.Handler — auth success (crypto binding) and IPCP up.
func (s *Session) Authenticated(ntResponse [mschap.NTResponseLen]byte) {
	hlak := mschap.ClientHLAK(s.cfg.Password, ntResponse)
	state := s.tlsConn.ConnectionState()
	if len(state.PeerCertificates) == 0 {
		s.logger.Printf("tunnel: no server certificate for crypto binding")
		return
	}
	pkt, err := sstp.BuildCallConnected(s.serverNonce, state.PeerCertificates[0].Raw, hlak)
	if err != nil {
		s.fail(fmt.Errorf("tunnel: build CallConnected: %w", err))
		return
	}
	if err := s.writePacket(pkt); err != nil {
		s.fail(fmt.Errorf("tunnel: send CallConnected: %w", err))
		return
	}
	s.logger.Printf("tunnel: crypto binding sent")
}

func (s *Session) NetworkUp(cfg ppp.IPConfig) {
	s.result.LocalIP = cfg.LocalIP
	s.result.PeerIP = cfg.PeerIP
	s.result.DNS = cfg.DNS
	s.result.LocalIP6 = cfg.LocalIP6
	s.result.PeerIP6 = cfg.PeerIP6
	s.result.IPv6Negotiated = cfg.LocalIP6 != nil && cfg.PeerIP6 != nil
	close(s.ipReady)
	if s.onState != nil {
		s.onState(StateConnected, nil)
	}
}

func (s *Session) Closed(err error) { s.fail(err) }

func (s *Session) readLoop() {
	for {
		control, body, err := wire.ReadPacket(s.tlsConn)
		if err != nil {
			s.fail(fmt.Errorf("tunnel: read: %w", err))
			return
		}
		if control {
			msg, err := wire.ParseControl(body)
			if err != nil {
				s.logger.Printf("tunnel: malformed control: %v", err)
				continue
			}
			switch msg.Type {
			case wire.MsgCallDisconnect:
				s.fail(errors.New("tunnel: server disconnected"))
				return
			case wire.MsgEchoRequest:
				resp, _ := wire.EncodeControl(wire.MsgEchoResponse, nil)
				_ = s.writePacket(resp)
			case wire.MsgCallConnected:
				s.logger.Printf("tunnel: server crypto binding ack")
			default:
				s.logger.Printf("tunnel: unhandled control %#x", msg.Type)
			}
			continue
		}
		if ipPacket, ok := ppp.IsIP(body); ok {
			s.down.Add(uint64(len(ipPacket)))
			select {
			case s.inbound <- ipPacket:
			case <-s.done:
				return
			default:
				// Queue full: drop. A consumer that stopped reading has a
				// bigger problem, and blocking the TLS reader would stall
				// PPP control too.
				s.logger.Printf("tunnel: inbound queue full, dropping packet")
			}
			continue
		}
		s.ppp.Receive(body)
	}
}

// startKeepAlive sends LCP Echo-Requests periodically; a dead peer surfaces
// as a read/write error instead of a silently black-holed tunnel.
func (s *Session) startKeepAlive() {
	iv := s.cfg.KeepAlive
	if iv == 0 {
		iv = 30 * time.Second
	}
	if iv < 0 {
		return
	}
	go func() {
		t := time.NewTicker(iv)
		defer t.Stop()
		for {
			select {
			case <-s.done:
				return
			case <-t.C:
				ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
				if err := s.ppp.SendEcho(ctx); err != nil {
					s.logger.Printf("tunnel: keepalive: %v", err)
				}
				cancel()
			}
		}
	}()
}
