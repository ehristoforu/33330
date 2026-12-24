package awgmode

import (
	"net"
	"testing"
	"time"
)

func TestSendPhase1DecoyBurstWithTTL(t *testing.T) {
	ln, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()
	addr := ln.LocalAddr().String()
	done := make(chan int, 1)
	go func() {
		_ = ln.SetReadDeadline(time.Now().Add(2 * time.Second))
		buf := make([]byte, 2048)
		n, _, err := ln.ReadFromUDP(buf)
		if err != nil {
			done <- 0
			return
		}
		done <- n
	}()
	if err := SendPhase1DecoyBurstWithTTL(addr, 6, 3, 42); err != nil {
		t.Fatalf("send: %v", err)
	}
	select {
	case n := <-done:
		if n < 64 {
			t.Fatalf("received %d bytes", n)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("no decoy arrived")
	}
	if err := SendPhase1DecoyBurst("127.0.0.1:1", 6, 7); err != nil {
		t.Fatalf("udp send error: %v", err)
	}
}
