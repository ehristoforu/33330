package ppp

import (
	"errors"
	"net"
	"testing"
	"time"
)

// TestIPv6CPSilentServerDegrades: a peer that never answers IPv6CP does not
// implement it, so the client gives up after its request budget and the link
// comes up on IPv4. The requests are retransmitted within the budget first.
func TestIPv6CPSilentServerDegrades(t *testing.T) {
	fastIPv6Budget(t)
	tr := &captureTransport{}
	h := newIPv6Handler()
	s := New("User", "pass", tr, h)
	s.SetIPv6(true)
	runToIPv6Phase(t, s, tr)

	h.waitUp(t)
	if got := countIPv6CP(tr); got != maxIPv6Configure {
		t.Errorf("IPv6CP requests sent = %d, want the full budget of %d", got, maxIPv6Configure)
	}
	cfg := h.config()
	if cfg.LocalIP6 != nil || cfg.PeerIP6 != nil {
		t.Errorf("link negotiated IPv6 against a silent peer: local %v peer %v", cfg.LocalIP6, cfg.PeerIP6)
	}
	if !cfg.LocalIP.Equal(net.IPv4(10, 0, 0, 5)) {
		t.Errorf("IPv4 addressing lost: %v", cfg.LocalIP)
	}
	if err := h.closed(); err != nil {
		t.Errorf("unexpected Closed(%v)", err)
	}
}

// TestIPv6CPStrictRejectFailsLink: with SetIPv6Strict the same rejection that
// degrades above kills the link instead — the caller demanded IPv6.
func TestIPv6CPStrictRejectFailsLink(t *testing.T) {
	tr := &captureTransport{}
	h := newIPv6Handler()
	s := New("User", "pass", tr, h)
	s.SetIPv6(true)
	s.SetIPv6Strict(true)
	runToIPv6Phase(t, s, tr)

	req := tr.lastCP(t, ProtocolIPv6CP)
	deliver(s, ProtocolIPv6CP, codeConfigureReject, req.ID, req.Body)
	resent := tr.lastCP(t, ProtocolIPv6CP)
	deliver(s, ProtocolIPv6CP, codeConfigureAck, resent.ID, resent.Body)
	deliver(s, ProtocolIPv6CP, codeConfigureRequest, 30, marshalOptions([]option{
		{Type: optInterfaceIdentifier, Value: testPeerIID},
	}))

	select {
	case <-h.upCh:
		t.Fatal("strict link came up without a negotiated IID")
	default:
	}
	if err := h.closed(); !errors.Is(err, ErrIPv6Negotiation) {
		t.Fatalf("Closed error = %v, want one satisfying errors.Is(err, ErrIPv6Negotiation)", err)
	}
	if h.upCount() != 0 {
		t.Error("NetworkUp fired on a strict link that failed IPv6CP")
	}
}

// TestIPv6CPStrictSilentServerFailsLink: silence is also a failed IPv6
// negotiation when the link is strict.
func TestIPv6CPStrictSilentServerFailsLink(t *testing.T) {
	fastIPv6Budget(t)
	tr := &captureTransport{}
	h := newIPv6Handler()
	s := New("User", "pass", tr, h)
	s.SetIPv6(true)
	s.SetIPv6Strict(true)
	runToIPv6Phase(t, s, tr)

	select {
	case <-h.closedCh:
	case <-time.After(5 * time.Second):
		t.Fatal("timed out waiting for the strict link to fail")
	}
	if err := h.closed(); !errors.Is(err, ErrIPv6Negotiation) {
		t.Fatalf("Closed error = %v, want ErrIPv6Negotiation", err)
	}
	if h.upCount() != 0 {
		t.Error("NetworkUp fired on a strict link that failed IPv6CP")
	}
}

// TestIPv6DisabledIgnoresIPv6CPFrames pins the default: without SetIPv6 the
// link is exactly the IPv4 link it always was — up as soon as IPCP settles,
// and IPv6CP frames from the server are ignored, not answered.
func TestIPv6DisabledIgnoresIPv6CPFrames(t *testing.T) {
	tr := &captureTransport{}
	h := newIPv6Handler()
	s := New("User", "pass", tr, h)
	runToIPv6Phase(t, s, tr)

	h.waitUp(t)
	sent := len(tr.frames)
	deliver(s, ProtocolIPv6CP, codeConfigureRequest, 40, marshalOptions([]option{
		{Type: optInterfaceIdentifier, Value: testPeerIID},
	}))
	if len(tr.frames) != sent {
		t.Errorf("client answered IPv6CP while disabled (%d extra frames)", len(tr.frames)-sent)
	}
	if got := countIPv6CP(tr); got != 0 {
		t.Errorf("client sent %d IPv6CP frames while disabled", got)
	}
	cfg := h.config()
	if cfg.LocalIP6 != nil || cfg.PeerIP6 != nil {
		t.Errorf("disabled link reported IPv6: %v / %v", cfg.LocalIP6, cfg.PeerIP6)
	}
	if !cfg.LocalIP.Equal(net.IPv4(10, 0, 0, 5)) {
		t.Errorf("IPv4 addressing wrong: %v", cfg.LocalIP)
	}
}
