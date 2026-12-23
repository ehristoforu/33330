package awgmode

import (
	"testing"
)

func TestNormalizeIncomingClearsReservedBytes(t *testing.T) {
	b := &reservedBind{reserved: [3]byte{0x6c, 0x7d, 0x01}, enabled: true, h2: 2, h4: 4}
	response := make([]byte, 92)
	response[0] = 2
	response[1], response[2], response[3] = 0x6c, 0x7d, 0x01
	b.normalizeIncoming(response)
	if response[0] != 2 || response[1] != 0 || response[2] != 0 || response[3] != 0 {
		t.Fatalf("response header not normalized: %v", response[:4])
	}
	transport := make([]byte, 48)
	transport[0] = 4
	transport[1], transport[2], transport[3] = 0x6c, 0x7d, 0x01
	b.normalizeIncoming(transport)
	if transport[0] != 4 || transport[1] != 0 || transport[2] != 0 || transport[3] != 0 {
		t.Fatalf("transport header not normalized: %v", transport[:4])
	}
	plain := make([]byte, 48)
	plain[0] = 4
	plain[1], plain[2], plain[3] = 1, 2, 3
	b.normalizeIncoming(plain)
	if plain[1] != 1 || plain[2] != 2 || plain[3] != 3 {
		t.Fatalf("unrelated packet modified: %v", plain[:4])
	}
}
