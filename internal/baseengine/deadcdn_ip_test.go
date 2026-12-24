package baseengine

import (
	"net/netip"
	"testing"
	"time"
)

func TestDeadCDNIPTrackerProvenStrikes(t *testing.T) {
	now := time.Unix(1_700_000_000, 0)
	ip := netip.MustParseAddr("176.59.127.16")
	tr := newDeadCDNIPTracker()
	tr.markOK(ip, now)
	if tr.noteFailure(ip, now.Add(time.Second)) {
		t.Fatal("proven ip must not die from one failure")
	}
	if !tr.noteFailure(ip, now.Add(2*time.Second)) {
		t.Fatal("proven ip should die from repeated failure")
	}
	if !tr.deadIP(ip, now.Add(3*time.Second)) {
		t.Fatal("ip must be marked dead")
	}
	if tr.deadIP(ip, now.Add(310*time.Second)) {
		t.Fatal("dead mark must expire")
	}
	other := netip.MustParseAddr("176.59.127.15")
	if !tr.noteFailure(other, now) {
		t.Fatal("unproven ip dies immediately")
	}
	if !deadCDNHost("rr5---sn-abc.googlevideo.com") || deadCDNHost("www.youtube.com") {
		t.Fatal("dead cdn host filter mismatch")
	}
}
