package ppp

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
)

// --- LCP ---

func (s *Session) sendLCPConfigReq() {
	var opts []option
	if s.lcpUseMRU {
		var mru [2]byte
		binary.BigEndian.PutUint16(mru[:], s.lcpMRU)
		opts = append(opts, option{Type: optMRU, Value: mru[:]})
	}
	if s.lcpUseMagic {
		var magic [4]byte
		binary.BigEndian.PutUint32(magic[:], s.magic)
		opts = append(opts, option{Type: optMagic, Value: magic[:]})
	}
	s.lcpReqID = s.nextID()
	s.lcpConfigReq = cpPacket{Code: codeConfigureRequest, ID: s.lcpReqID, Body: marshalOptions(opts)}.marshal()
	s.resendLCPConfigReq()
}

// resendLCPConfigReq (re)transmits the outstanding LCP Configure-Request and
// re-arms the Restart timer, reusing the original identifier.
func (s *Session) resendLCPConfigReq() {
	s.send(ProtocolLCP, s.lcpConfigReq)
	s.lcpRestart.arm(s.withLock, s.resendLCPConfigReq, func() {
		s.failLocked(fmt.Errorf("ppp: no reply to the LCP Configure-Request"))
	})
}

// withLock runs fn with the session locked, for the Restart timer's callback.
func (s *Session) withLock(fn func()) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.phase == phaseClosed {
		return
	}
	fn()
}

// applyLCPNak adopts the values the peer suggested for our request (e.g. a
// smaller MRU) so the next request converges.
func (s *Session) applyLCPNak(body []byte) {
	opts, ok := parseOptions(body)
	if !ok {
		return
	}
	for _, o := range opts {
		switch o.Type {
		case optMRU:
			if len(o.Value) == 2 {
				s.lcpMRU = binary.BigEndian.Uint16(o.Value)
			}
		case optMagic:
			if len(o.Value) == 4 {
				s.magic = binary.BigEndian.Uint32(o.Value)
			}
		}
	}
}

// applyLCPReject drops options the peer refused to understand (SoftEther rejects
// Magic-Number, for one) so the next request omits them.
func (s *Session) applyLCPReject(body []byte) {
	opts, ok := parseOptions(body)
	if !ok {
		return
	}
	for _, o := range opts {
		switch o.Type {
		case optMRU:
			s.lcpUseMRU = false
		case optMagic:
			s.lcpUseMagic = false
		}
	}
}

func (s *Session) handleLCP(payload []byte) {
	pkt, ok := parseCP(payload)
	if !ok {
		return
	}
	// Any LCP reply proves the peer is alive, so the Restart budget for the next
	// request starts fresh.
	s.lcpRestart.alive()
	switch pkt.Code {
	case codeConfigureRequest:
		s.handleLCPConfigReq(pkt)
	case codeConfigureAck:
		if pkt.ID == s.lcpReqID {
			s.lcpRestart.stop()
			s.lcpLocalOpen = true
			s.maybeLCPUp()
		}
	case codeConfigureNak:
		if pkt.ID == s.lcpReqID {
			s.applyLCPNak(pkt.Body)
			s.sendLCPConfigReq()
		}
	case codeConfigureReject:
		if pkt.ID == s.lcpReqID {
			s.applyLCPReject(pkt.Body)
			s.sendLCPConfigReq()
		}
	case codeTerminateRequest:
		s.send(ProtocolLCP, cpPacket{Code: codeTerminateAck, ID: pkt.ID}.marshal())
		s.failLocked(fmt.Errorf("ppp: peer closed the link"))
	case codeEchoRequest:
		s.sendEchoReply(pkt)
	case codeEchoReply:
		if s.echoWait != nil && pkt.ID == s.echoID {
			close(s.echoWait)
			s.echoWait = nil
		}
	}
}

// maxAuthNaks bounds how many times we will Configure-Nak the peer's auth
// protocol before giving up, so a server that only ever offers something we
// cannot do (e.g. PAP) fails cleanly instead of looping forever.
const maxAuthNaks = 5

func (s *Session) handleLCPConfigReq(pkt cpPacket) {
	opts, ok := parseOptions(pkt.Body)
	if !ok {
		return
	}
	var rejected, naked []option
	for _, o := range opts {
		switch o.Type {
		case optMRU, optMagic, optQuality, optPFC, optACFC:
			// Acceptable: we send full frames regardless, so compression options
			// only permit, never require, and cost us nothing to accept.
		case optAuthProto:
			if string(o.Value) != string(authMSCHAPv2) {
				// We only implement MS-CHAPv2. The option is understood but its value
				// is unacceptable, so Nak it proposing MS-CHAPv2 rather than Reject —
				// servers such as SoftEther offer PAP first and re-offer MS-CHAPv2
				// when Nak'd.
				naked = append(naked, option{Type: optAuthProto, Value: authMSCHAPv2})
			}
		default:
			rejected = append(rejected, o)
		}
	}
	switch {
	case len(rejected) > 0:
		// Reject takes priority over Nak (RFC 1661 6): drop options we do not
		// recognise; the peer re-requests without them and we then settle auth.
		s.send(ProtocolLCP, cpPacket{Code: codeConfigureReject, ID: pkt.ID, Body: marshalOptions(rejected)}.marshal())
	case len(naked) > 0:
		s.lcpAuthNaks++
		if s.lcpAuthNaks > maxAuthNaks {
			s.failLocked(fmt.Errorf("ppp: server offers no auth protocol we support (need MS-CHAPv2)"))
			return
		}
		s.send(ProtocolLCP, cpPacket{Code: codeConfigureNak, ID: pkt.ID, Body: marshalOptions(naked)}.marshal())
	default:
		// This request is acceptable as-is. Whether it asked for authentication
		// decides what happens after LCP: an Auth-Protocol option present here means
		// a CHAP challenge is coming, its absence means the link authenticates
		// elsewhere (Fortinet) and proceeds straight to IPCP.
		s.peerRequiresAuth = hasAuthProto(opts)
		s.send(ProtocolLCP, cpPacket{Code: codeConfigureAck, ID: pkt.ID, Body: pkt.Body}.marshal())
		s.lcpRemoteOpen = true
		s.maybeLCPUp()
	}
}

// hasAuthProto reports whether an option list requests link authentication.
func hasAuthProto(opts []option) bool {
	for _, o := range opts {
		if o.Type == optAuthProto {
			return true
		}
	}
	return false
}

// ErrLinkClosed reports an echo on a link that is no longer up.
var ErrLinkClosed = errors.New("ppp: link is closed")

// SendEcho sends an LCP Echo-Request and waits for the peer's Echo-Reply.
//
// This is PPP's own liveness check (RFC 1661 section 5.8) and it is the right
// probe for any carrier that can go quiet without erroring: it travels the same
// path the data does, so it tests that path rather than a control connection
// sitting beside it.
//
// This end has always answered a peer's Echo-Request and never sent one. Half a
// mechanism proves this end alive to the peer and learns nothing about the
// peer, which is the wrong half to have on a client.
func (s *Session) SendEcho(ctx context.Context) error {
	s.mu.Lock()
	if s.phase == phaseClosed {
		s.mu.Unlock()
		return ErrLinkClosed
	}
	wait := s.echoWait
	if wait == nil {
		wait = make(chan struct{})
		s.echoWait, s.echoID = wait, s.nextID()
		var magic [4]byte
		binary.BigEndian.PutUint32(magic[:], s.magic)
		s.send(ProtocolLCP, cpPacket{Code: codeEchoRequest, ID: s.echoID, Body: magic[:]}.marshal())
	}
	s.mu.Unlock()

	select {
	case <-wait:
		s.mu.Lock()
		closed := s.phase == phaseClosed
		s.mu.Unlock()
		if closed {
			return ErrLinkClosed
		}
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (s *Session) sendEchoReply(req cpPacket) {
	var magic [4]byte
	binary.BigEndian.PutUint32(magic[:], s.magic)
	// Echo-Reply body is our magic number followed by the request's data.
	body := magic[:]
	if len(req.Body) >= 4 {
		body = append(magic[:], req.Body[4:]...)
	}
	s.send(ProtocolLCP, cpPacket{Code: codeEchoReply, ID: req.ID, Body: body}.marshal())
}

func (s *Session) maybeLCPUp() {
	if s.phase != phaseLCP || !s.lcpLocalOpen || !s.lcpRemoteOpen {
		return
	}
	if s.peerRequiresAuth {
		s.phase = phaseAuth // wait for the server's MS-CHAPv2 challenge
		return
	}
	// No authentication was negotiated: skip straight to IPCP.
	s.phase = phaseIPCP
	s.startIPCP()
}
