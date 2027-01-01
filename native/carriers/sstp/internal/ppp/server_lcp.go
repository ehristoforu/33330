package ppp

import (
	"encoding/binary"
	"fmt"
)

// --- LCP ---

func (s *ServerSession) sendLCPConfigReq() {
	var magic [4]byte
	binary.BigEndian.PutUint32(magic[:], s.magic)
	var opts []option
	if !s.cfg.NoAuth {
		// The authenticator is the side that requests an Auth-Protocol; omitting it
		// is how the peer is told this link does no PPP-level authentication.
		opts = append(opts, option{Type: optAuthProto, Value: authMSCHAPv2})
	}
	if !s.lcpNoMagic {
		opts = append(opts, option{Type: optMagic, Value: magic[:]})
	}
	s.lcpReqID = s.nextID()
	s.lcpConfigReq = cpPacket{Code: codeConfigureRequest, ID: s.lcpReqID, Body: marshalOptions(opts)}.marshal()
	s.resendLCPConfigReq()
}

// resendLCPConfigReq (re)transmits the outstanding LCP Configure-Request and
// re-arms the Restart timer, reusing the original identifier.
func (s *ServerSession) resendLCPConfigReq() {
	s.send(ProtocolLCP, s.lcpConfigReq)
	s.lcpRestart.arm(s.withLock, s.resendLCPConfigReq, func() {
		s.failLocked(fmt.Errorf("ppp: no reply to the LCP Configure-Request"))
	})
}

func (s *ServerSession) handleLCP(payload []byte) {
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
	case codeConfigureNak, codeConfigureReject:
		if s.cfg.NoAuth {
			// The only option we sent is Magic-Number; a client that will not accept
			// it can run without it, so drop it and re-request rather than fail.
			s.lcpNoMagic = true
			s.sendLCPConfigReq()
			return
		}
		// The client rejected or naked our request (auth-proto or magic). We require
		// MS-CHAPv2, so a client that will not accept it cannot proceed.
		s.failLocked(fmt.Errorf("ppp: client rejected MS-CHAPv2 authentication"))
	case codeTerminateRequest:
		s.send(ProtocolLCP, cpPacket{Code: codeTerminateAck, ID: pkt.ID}.marshal())
		s.failLocked(fmt.Errorf("ppp: client closed the link"))
	case codeEchoRequest:
		s.sendEchoReply(pkt)
	}
}

func (s *ServerSession) handleLCPConfigReq(pkt cpPacket) {
	opts, ok := parseOptions(pkt.Body)
	if !ok {
		return
	}
	var rejected []option
	for _, o := range opts {
		switch o.Type {
		case optMRU, optMagic, optQuality, optPFC, optACFC:
			// Acceptable: we send full frames regardless.
		default:
			rejected = append(rejected, o)
		}
	}
	if len(rejected) > 0 {
		s.send(ProtocolLCP, cpPacket{Code: codeConfigureReject, ID: pkt.ID, Body: marshalOptions(rejected)}.marshal())
		return
	}
	s.send(ProtocolLCP, cpPacket{Code: codeConfigureAck, ID: pkt.ID, Body: pkt.Body}.marshal())
	s.lcpRemoteOpen = true
	s.maybeLCPUp()
}

func (s *ServerSession) sendEchoReply(req cpPacket) {
	var magic [4]byte
	binary.BigEndian.PutUint32(magic[:], s.magic)
	body := magic[:]
	if len(req.Body) >= 4 {
		body = append(magic[:], req.Body[4:]...)
	}
	s.send(ProtocolLCP, cpPacket{Code: codeEchoReply, ID: req.ID, Body: body}.marshal())
}

func (s *ServerSession) maybeLCPUp() {
	if s.phase != phaseLCP || !s.lcpLocalOpen || !s.lcpRemoteOpen {
		return
	}
	if s.cfg.NoAuth {
		// No PPP authentication: the carrier authenticated already, so assign the
		// address straight away.
		s.phase = phaseIPCP
		s.sendIPCPConfigReq()
		return
	}
	s.phase = phaseAuth
	s.sendChallenge()
}
