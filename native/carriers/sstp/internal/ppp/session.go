package ppp

import (
	"crypto/rand"
	"encoding/binary"
	"errors"
	"fmt"
	"net"
	"sync"

	"swiftsstp/internal/mschap"
)

// ErrAuth reports an MS-CHAPv2 exchange the peer refused: a CHAP Failure, or a
// Success whose authenticator does not verify. Both are the same fact to a
// caller -- the credentials are wrong -- and both must be distinguishable from
// a transport fault, because `veepin connect -retry` treats a credential
// failure as permanent and everything else as an outage worth waiting out.
//
// A mismatched authenticator is on this side of the line deliberately. It means
// the peer proved it does not know the password, which is a failed
// authentication and not a malformed packet, even though what arrived was
// well-formed.
var ErrAuth = errors.New("ppp: authentication failed")

// LCP option types (RFC 1661 section 6).
const (
	optMRU       = 1
	optAuthProto = 3
	optQuality   = 4
	optMagic     = 5
	optPFC       = 7
	optACFC      = 8
)

// IPCP option types (RFC 1332).
const (
	optIPAddress    = 3
	optPrimaryDNS   = 0x81
	optSecondaryDNS = 0x83
)

// authMSCHAPv2 is the LCP Auth-Protocol option value for MS-CHAPv2: the CHAP
// protocol number followed by the MS-CHAPv2 algorithm identifier.
var authMSCHAPv2 = []byte{0xc2, 0x23, 0x81}

// DefaultMRU is the maximum receive unit this package advertises, comfortably
// inside a TLS record over a typical path.
const DefaultMRU = 1400

// defaultMRU is the unexported spelling the session code uses.
const defaultMRU = DefaultMRU

// IPConfig is the network configuration IPCP assigns the client. PeerIP is the
// server's own inner address (from its IPCP Configure-Request); the tunnel uses
// it as the point-to-point gateway.
//
// LocalIP6/PeerIP6 carry the IPv6CP interface identifiers (RFC 5072), not full
// addresses: IPv6CP negotiates the 64-bit IIDs the link endpoints use, and each
// side forms its own address from them (typically fe80:: plus the IID). Both
// are nil when IPv6CP was not negotiated or was never requested — most SSTP
// servers, SoftEther among them, do not implement IPv6CP at all.
type IPConfig struct {
	LocalIP  net.IP
	PeerIP   net.IP
	DNS      []net.IP
	LocalIP6 net.IP
	PeerIP6  net.IP
}

// Handler receives the PPP session's lifecycle events. The SSTP layer implements
// it: on Authenticated it computes the crypto binding and sends Call Connected,
// and on NetworkUp the tunnel is ready to carry IP.
type Handler interface {
	Authenticated(ntResponse [mschap.NTResponseLen]byte)
	NetworkUp(cfg IPConfig)
	Closed(err error)
}

// Transport sends a fully-framed PPP packet; the SSTP layer wraps it in a data
// packet on the TLS connection.
type Transport interface {
	SendPPP(frame []byte) error
}

type phase int

const (
	phaseLCP phase = iota
	phaseAuth
	phaseIPCP
	phaseIPv6CP
	phaseUp
	phaseClosed
)

// Session is a PPP client link: it negotiates LCP, authenticates with
// MS-CHAPv2, and negotiates IPCP, then carries IP. It is driven by received
// packets, with one timer: the RFC 1661 Restart timer covering an outstanding
// Configure-Request, which only fires on a lossy carrier such as L2TP's
// unreliable data channel (see restart.go).
type Session struct {
	username, password string
	tr                 Transport
	h                  Handler

	mu    sync.Mutex
	phase phase
	magic uint32
	reqID byte

	lcpRestart, ipcpRestart restartTimer

	lcpReqID                    byte
	lcpConfigReq                []byte // the outstanding request, for retransmission
	lcpLocalOpen, lcpRemoteOpen bool
	lcpAuthNaks                 int
	lcpUseMRU, lcpUseMagic      bool
	lcpMRU                      uint16
	// peerRequiresAuth records whether the server's accepted LCP Configure-Request
	// carried an Auth-Protocol option. When it did not — as with Fortinet, whose
	// HTTPS layer already authenticated — there is no CHAP exchange and the link
	// goes straight from LCP to IPCP. SSTP servers always request auth, so this is
	// true there and the MS-CHAPv2 path is unchanged.
	peerRequiresAuth bool

	ipcpReqID                     byte
	ipcpConfigReq                 []byte // the outstanding request, for retransmission
	ipcpLocalOpen, ipcpRemoteOpen bool
	reqIP, reqDNS1, reqDNS2       net.IP
	peerIP                        net.IP

	// IPv6CP (RFC 5072) state, mirroring the IPCP block above. Negotiation runs
	// after IPCP when SetIPv6 enabled it, and the link does not report up until
	// it either completes or is abandoned, so the caller learns the IPv6
	// identifiers (or their absence) in the same NetworkUp event as the IPv4
	// addresses. ipv6Enabled/ipv6Strict are written only before Start.
	ipv6Enabled, ipv6Strict       bool
	ipv6ReqID                     byte
	ipv6ConfigReq                 []byte // the outstanding request, for retransmission
	ipv6LocalOpen, ipv6RemoteOpen bool
	reqIID, peerIID               []byte // 8-byte interface identifiers; nil = none/absent
	ipv6Restart                   restartTimer

	authChallenge, peerChallenge [mschap.ChallengeLen]byte
	ntResponse                   [mschap.NTResponseLen]byte

	// echoID is the identifier of the LCP Echo-Request a probe is waiting on,
	// and echoWait the channel closed when the matching Echo-Reply arrives (or
	// the link dies). LCP matches a reply to its request by identifier, so that
	// is what this keys on rather than the magic number, which says whose link
	// it is and not which question it answers.
	echoID   byte
	echoWait chan struct{}
}

// New builds a PPP client session that authenticates as username/password,
// sends frames through tr, and reports events to h.
func New(username, password string, tr Transport, h Handler) *Session {
	var magic [4]byte
	_, _ = rand.Read(magic[:])
	return &Session{
		username:    username,
		password:    password,
		tr:          tr,
		h:           h,
		magic:       binary.BigEndian.Uint32(magic[:]),
		lcpUseMRU:   true,
		lcpUseMagic: true,
		lcpMRU:      defaultMRU,
	}
}

// SetMRU overrides the LCP MRU advertised to the peer, which caps the size of
// PPP frames we accept from the server (and, by symmetry convention, the size
// we send). Call before Start. Values outside a sane path MTU range are clamped.
func (s *Session) SetMRU(mru int) {
	if mru < 576 {
		mru = 576
	}
	if mru > 1500 {
		mru = 1500
	}
	s.lcpMRU = uint16(mru)
}

// SetIPv6 enables IPv6CP (RFC 5072) negotiation, which runs after IPCP and
// before the link reports up. Call before Start. Servers without IPv6CP support
// are not fatal by default: the negotiation is abandoned after a small request
// budget and the link comes up carrying IPv4 alone. New leaves it disabled, so
// a session that never calls this behaves exactly as before.
func (s *Session) SetIPv6(enable bool) { s.ipv6Enabled = enable }

// SetIPv6Strict makes a link whose IPv6CP negotiation did not complete fail
// instead of degrading to IPv4-only. Call before Start; it is meaningful only
// alongside SetIPv6(true).
func (s *Session) SetIPv6Strict(strict bool) { s.ipv6Strict = strict }

// Start opens the link by sending the initial LCP Configure-Request.
func (s *Session) Start() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.sendLCPConfigReq()
}

// Receive dispatches one inbound PPP frame by protocol. The SSTP layer calls it
// for every data-packet payload during negotiation, and for control frames once
// the tunnel is up.
func (s *Session) Receive(frame []byte) {
	protocol, payload, ok := decodeFrame(frame)
	if !ok {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.phase == phaseClosed {
		return
	}
	switch protocol {
	case ProtocolLCP:
		s.handleLCP(payload)
	case ProtocolCHAP:
		s.handleCHAP(payload)
	case ProtocolIPCP:
		s.handleIPCP(payload)
	case ProtocolIPv6CP:
		s.handleIPv6CP(payload)
	}
}

func (s *Session) send(protocol uint16, payload []byte) {
	if err := s.tr.SendPPP(encodeFrame(protocol, payload)); err != nil {
		s.failLocked(fmt.Errorf("ppp: send: %w", err))
	}
}

func (s *Session) nextID() byte {
	s.reqID++
	return s.reqID
}

func (s *Session) failLocked(err error) {
	if s.phase == phaseClosed {
		return
	}
	s.phase = phaseClosed
	s.lcpRestart.stop()
	s.ipcpRestart.stop()
	s.ipv6Restart.stop()
	// Release a probe blocked on a reply that is never coming, so a link that
	// has already declared itself dead does not also cost the caller a timeout.
	if s.echoWait != nil {
		close(s.echoWait)
		s.echoWait = nil
	}
	s.h.Closed(err)
}

// --- MS-CHAPv2 authentication ---

func (s *Session) handleCHAP(payload []byte) {
	pkt, ok := parseCP(payload)
	if !ok {
		return
	}
	switch pkt.Code {
	case chapChallenge:
		ac, _, ok := parseChallenge(pkt.Body)
		if !ok {
			s.failLocked(fmt.Errorf("ppp: malformed MS-CHAPv2 challenge"))
			return
		}
		s.authChallenge = ac
		body, pc, nt, err := buildResponse(ac, s.username, s.password)
		if err != nil {
			s.failLocked(err)
			return
		}
		s.peerChallenge, s.ntResponse = pc, nt
		s.send(ProtocolCHAP, cpPacket{Code: chapResponse, ID: pkt.ID, Body: body}.marshal())
	case chapSuccess:
		if err := verifySuccess(pkt.Body, s.authChallenge, s.peerChallenge, s.username, s.password, s.ntResponse); err != nil {
			s.failLocked(err)
			return
		}
		s.h.Authenticated(s.ntResponse)
		s.phase = phaseIPCP
		s.startIPCP()
	case chapFailure:
		s.failLocked(fmt.Errorf("%w: %s", ErrAuth, failureMessage(pkt.Body)))
	}
}
