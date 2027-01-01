package ppp

import (
	"sync"
	"testing"
	"time"

	"swiftsstp/internal/mschap"
)

// ipv6Handler records the session's events and signals NetworkUp/Closed on
// channels, so tests can wait without racing the Restart timer, which fires on
// its own goroutine.
type ipv6Handler struct {
	mu       sync.Mutex
	cfg      IPConfig
	err      error
	ups      int
	upCh     chan struct{}
	closedCh chan struct{}
}

func newIPv6Handler() *ipv6Handler {
	return &ipv6Handler{
		upCh:     make(chan struct{}, 1),
		closedCh: make(chan struct{}, 1),
	}
}

func (h *ipv6Handler) Authenticated(nt [mschap.NTResponseLen]byte) {}

func (h *ipv6Handler) NetworkUp(cfg IPConfig) {
	h.mu.Lock()
	h.cfg = cfg
	h.ups++
	h.mu.Unlock()
	select {
	case h.upCh <- struct{}{}:
	default:
	}
}

func (h *ipv6Handler) Closed(err error) {
	h.mu.Lock()
	if h.err == nil {
		h.err = err
	}
	h.mu.Unlock()
	select {
	case h.closedCh <- struct{}{}:
	default:
	}
}

func (h *ipv6Handler) config() IPConfig {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.cfg
}

func (h *ipv6Handler) closed() error {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.err
}

func (h *ipv6Handler) upCount() int {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.ups
}

// waitUp blocks until the link reports up, failing the test if it closes or
// stalls instead.
func (h *ipv6Handler) waitUp(t *testing.T) {
	t.Helper()
	select {
	case <-h.upCh:
	case <-h.closedCh:
		t.Fatalf("link closed instead of coming up: %v", h.closed())
	case <-time.After(5 * time.Second):
		t.Fatal("timed out waiting for NetworkUp")
	}
}

// runToIPv6Phase drives the scripted server through LCP, MS-CHAPv2 and IPCP
// up to the point where IPv6CP starts. On return, with SetIPv6(true) the link
// is in the IPv6CP phase and the client's IPv6CP Configure-Request is the most
// recent frame it sent.
func runToIPv6Phase(t *testing.T, s *Session, tr *captureTransport) {
	t.Helper()
	const username, password = "User", "pass"

	s.Start()
	req := tr.lastCP(t, ProtocolLCP)
	deliver(s, ProtocolLCP, codeConfigureAck, req.ID, req.Body)
	deliver(s, ProtocolLCP, codeConfigureRequest, 1, marshalOptions([]option{
		{Type: optMRU, Value: []byte{0x05, 0xdc}},
		{Type: optAuthProto, Value: authMSCHAPv2},
	}))

	var authCh [16]byte
	for i := range authCh {
		authCh[i] = byte(i + 1)
	}
	deliver(s, ProtocolCHAP, chapChallenge, 2, append([]byte{16}, authCh[:]...))
	resp := tr.lastCP(t, ProtocolCHAP)
	var peerCh [16]byte
	var ntResp [mschap.NTResponseLen]byte
	copy(peerCh[:], resp.Body[1:17])
	copy(ntResp[:], resp.Body[25:49])
	authString := mschap.AuthenticatorResponse(authCh, peerCh, username, password, ntResp)
	deliver(s, ProtocolCHAP, chapSuccess, 2, []byte(authString+" M=Welcome"))

	ipcpReq := tr.lastCP(t, ProtocolIPCP)
	nak := marshalOptions([]option{
		{Type: optIPAddress, Value: []byte{10, 0, 0, 5}},
		{Type: optPrimaryDNS, Value: []byte{8, 8, 8, 8}},
	})
	deliver(s, ProtocolIPCP, codeConfigureNak, ipcpReq.ID, nak)
	ipcpReq2 := tr.lastCP(t, ProtocolIPCP)
	deliver(s, ProtocolIPCP, codeConfigureAck, ipcpReq2.ID, ipcpReq2.Body)
	deliver(s, ProtocolIPCP, codeConfigureRequest, 20, marshalOptions([]option{
		{Type: optIPAddress, Value: []byte{10, 0, 0, 1}},
	}))
}

// fastIPv6Budget shrinks the IPv6CP request budget so a silent peer's give-up
// is observable in a test.
func fastIPv6Budget(t *testing.T) {
	t.Helper()
	old := ipv6CPRestartInterval
	ipv6CPRestartInterval = 20 * time.Millisecond
	t.Cleanup(func() { ipv6CPRestartInterval = old })
}

// countIPv6CP frames the client has sent.
func countIPv6CP(tr *captureTransport) int {
	n := 0
	for _, f := range tr.frames {
		if proto, _, ok := decodeFrame(f); ok && proto == ProtocolIPv6CP {
			n++
		}
	}
	return n
}

var testPeerIID = []byte{0x02, 0xaa, 0xbb, 0xcc, 0xdd, 0xee, 0xff, 0x01}
