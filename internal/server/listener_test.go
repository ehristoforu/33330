package server

import "testing"

func TestPlainHandshakeDetection(t *testing.T) {
	yes := [][]byte{
		[]byte("GETCONF_RAW:dev|pw"),
		[]byte("AUTH:dev|pw"),
		[]byte("DISCONNECT_RAW:dev"),
		{0xFF},
	}
	no := [][]byte{
		{},
		[]byte("hello"),
		[]byte("GETCONF_RAW"),
	}
	for _, p := range yes {
		if !isPlainHandshake(p) {
			t.Fatalf("%q must be plain", p)
		}
	}
	for _, p := range no {
		if isPlainHandshake(p) {
			t.Fatalf("%q must not be plain", p)
		}
	}
}
