package ppp

import (
	"fmt"
	"net"
)

// --- IPCP ---

func (s *Session) startIPCP() {
	s.reqIP = net.IPv4zero.To4()
	s.reqDNS1 = net.IPv4zero.To4()
	s.reqDNS2 = net.IPv4zero.To4()
	s.sendIPCPConfigReq()
}

func (s *Session) sendIPCPConfigReq() {
	opts := []option{{Type: optIPAddress, Value: s.reqIP}}
	if s.reqDNS1 != nil {
		opts = append(opts, option{Type: optPrimaryDNS, Value: s.reqDNS1})
	}
	if s.reqDNS2 != nil {
		opts = append(opts, option{Type: optSecondaryDNS, Value: s.reqDNS2})
	}
	s.ipcpReqID = s.nextID()
	s.ipcpConfigReq = cpPacket{Code: codeConfigureRequest, ID: s.ipcpReqID, Body: marshalOptions(opts)}.marshal()
	s.resendIPCPConfigReq()
}

// resendIPCPConfigReq (re)transmits the outstanding IPCP Configure-Request and
// re-arms the Restart timer, reusing the original identifier.
func (s *Session) resendIPCPConfigReq() {
	s.send(ProtocolIPCP, s.ipcpConfigReq)
	s.ipcpRestart.arm(s.withLock, s.resendIPCPConfigReq, func() {
		s.failLocked(fmt.Errorf("ppp: no reply to the IPCP Configure-Request"))
	})
}

func (s *Session) handleIPCP(payload []byte) {
	pkt, ok := parseCP(payload)
	if !ok {
		return
	}
	s.ipcpRestart.alive()
	switch pkt.Code {
	case codeConfigureRequest:
		// Accept the server's own IPCP options and record its inner address, which
		// the tunnel uses as the point-to-point gateway.
		if opts, ok := parseOptions(pkt.Body); ok {
			for _, o := range opts {
				if o.Type == optIPAddress && len(o.Value) == 4 {
					s.peerIP = net.IP(append([]byte(nil), o.Value...))
				}
			}
		}
		s.send(ProtocolIPCP, cpPacket{Code: codeConfigureAck, ID: pkt.ID, Body: pkt.Body}.marshal())
		s.ipcpRemoteOpen = true
		s.maybeIPCPUp()
	case codeConfigureAck:
		if pkt.ID == s.ipcpReqID {
			s.ipcpRestart.stop()
			s.ipcpLocalOpen = true
			s.maybeIPCPUp()
		}
	case codeConfigureNak:
		s.adoptIPCPValues(pkt.Body)
		s.sendIPCPConfigReq()
	case codeConfigureReject:
		s.dropRejectedIPCP(pkt.Body)
		s.sendIPCPConfigReq()
	}
}

// adoptIPCPValues takes the addresses the server suggested in a Configure-Nak
// and resubmits them, which is how the client learns its assigned IP and DNS.
func (s *Session) adoptIPCPValues(body []byte) {
	opts, ok := parseOptions(body)
	if !ok {
		return
	}
	for _, o := range opts {
		if len(o.Value) != 4 {
			continue
		}
		v := net.IP(append([]byte(nil), o.Value...))
		switch o.Type {
		case optIPAddress:
			s.reqIP = v
		case optPrimaryDNS:
			s.reqDNS1 = v
		case optSecondaryDNS:
			s.reqDNS2 = v
		}
	}
}

// dropRejectedIPCP removes options the server rejected (commonly the DNS
// requests) so the resent request can converge.
func (s *Session) dropRejectedIPCP(body []byte) {
	opts, ok := parseOptions(body)
	if !ok {
		return
	}
	for _, o := range opts {
		switch o.Type {
		case optPrimaryDNS:
			s.reqDNS1 = nil
		case optSecondaryDNS:
			s.reqDNS2 = nil
		}
	}
}

func (s *Session) maybeIPCPUp() {
	if s.phase != phaseIPCP || !s.ipcpLocalOpen || !s.ipcpRemoteOpen {
		return
	}
	if s.ipv6Enabled {
		// IPv6CP follows IPCP and precedes the up event, so both families'
		// results reach the caller in one NetworkUp (see ipv6cp.go).
		s.phase = phaseIPv6CP
		s.startIPv6CP()
		return
	}
	s.bringUpLocked()
}

// bringUpLocked reports the negotiated configuration to the handler. The IPv6
// fields are set only when IPv6CP completed with a usable identifier on each
// side; with SetIPv6Strict an incomplete IPv6 negotiation fails the link
// instead of degrading, which is the only way strictness manifests.
func (s *Session) bringUpLocked() {
	if s.phase != phaseIPCP && s.phase != phaseIPv6CP {
		return
	}
	negotiated := s.ipv6Enabled &&
		s.ipv6LocalOpen && s.ipv6RemoteOpen &&
		len(s.reqIID) == ipv6IIDLen && len(s.peerIID) == ipv6IIDLen
	if s.ipv6Enabled && s.ipv6Strict && !negotiated {
		s.failLocked(fmt.Errorf("%w: peer did not negotiate IPv6CP", ErrIPv6Negotiation))
		return
	}
	s.phase = phaseUp
	cfg := IPConfig{LocalIP: s.reqIP, PeerIP: s.peerIP}
	for _, d := range []net.IP{s.reqDNS1, s.reqDNS2} {
		if d != nil && !d.Equal(net.IPv4zero) {
			cfg.DNS = append(cfg.DNS, d)
		}
	}
	if negotiated {
		cfg.LocalIP6 = net.IP(append([]byte(nil), s.reqIID...))
		cfg.PeerIP6 = net.IP(append([]byte(nil), s.peerIID...))
	}
	s.h.NetworkUp(cfg)
}
