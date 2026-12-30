package proxy

import (
	"net/netip"
	"net/url"
	"testing"
	"time"
)

func TestEarlySessionLossRotatesSpare(t *testing.T) {
	ForgetEdgeFailures()
	t.Cleanup(ForgetEdgeFailures)
	const host = "p.m1.fastly-masque.net"
	server := host + ":2499"
	edge := netip.MustParseAddr("23.235.42.50")
	noteRecommended(&url.URL{Host: server}, true)
	t.Cleanup(func() {
		recommendedMu.Lock()
		delete(recommendedHosts, host)
		recommendedMu.Unlock()
	})
	workingSpares.Store(host, edge)
	noteSessionEnded(server, edge, 10*time.Second)
	if _, ok := workingSpare(host); !ok {
		t.Fatal("one early loss moved the working spare")
	}
	noteSessionEnded(server, edge, 10*time.Second)
	if _, ok := workingSpare(host); ok {
		t.Fatal("repeated early losses kept the working spare")
	}
	list := spareEdgesFor(host)
	if len(list) == 0 || list[len(list)-1] != edge {
		t.Fatalf("unstable edge is not moved last: %v", list)
	}
	noteSessionEnded(server, edge, time.Minute)
	if list := spareEdgesFor(host); len(list) == 0 || list[len(list)-1] != edge {
		t.Fatalf("a long session changed edge order: %v", list)
	}
}

func TestWatchedConnUploadInProgressIsBusy(t *testing.T) {
	w := newWatchedConn(nil)
	w.lastRead.Store(time.Now().Add(-time.Minute).UnixNano())
	w.writing.Store(1)
	now := time.Now()
	if w.uploadingSince(now) {
		t.Fatal("an old connection with no recent input counted as busy")
	}
	w.lastRead.Store(time.Now().UnixNano())
	if !w.uploadingSince(now) {
		t.Fatal("a write in progress is not busy")
	}
	w.writing.Store(0)
	w.lastWrite.Store(now.Add(time.Millisecond).UnixNano())
	if !w.uploadingSince(now) {
		t.Fatal("a write during the wait is not busy")
	}
}
