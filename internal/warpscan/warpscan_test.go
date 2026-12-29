package warpscan

import (
	"context"
	"encoding/base64"
	"encoding/binary"
	"net"
	"testing"
	"time"
)

func testPrivateKey() []byte {
	key := make([]byte, 32)
	for i := range key {
		key[i] = byte(i + 1)
	}
	return key
}

func testPublicKey(t *testing.T) []byte {
	t.Helper()
	key, err := base64.StdEncoding.DecodeString(defaultPeerPublicKey)
	if err != nil {
		t.Fatal(err)
	}
	return key
}

func TestBuildInitiationLayout(t *testing.T) {
	privateKey := testPrivateKey()
	peerPublic := testPublicKey(t)
	ephemeral := make([]byte, 32)
	for i := range ephemeral {
		ephemeral[i] = byte(200 - i)
	}
	message, err := buildInitiationWith(privateKey, peerPublic, ephemeral, 0x11223344)
	if err != nil {
		t.Fatal(err)
	}
	if len(message) != initiationSize {
		t.Fatalf("initiation length = %d, want %d", len(message), initiationSize)
	}
	if binary.LittleEndian.Uint32(message[0:4]) != messageTypeInitiation {
		t.Fatalf("unexpected message type")
	}
	if binary.LittleEndian.Uint32(message[4:8]) != 0x11223344 {
		t.Fatalf("unexpected sender index")
	}
	macKey := hashParts(labelMac1, peerPublic)
	wantMac1, err := keyedHash128(macKey[:], message[:116])
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 16; i++ {
		if message[116+i] != wantMac1[i] {
			t.Fatalf("mac1 mismatch at %d", i)
		}
		if message[132+i] != 0 {
			t.Fatalf("mac2 must be zero at %d", i)
		}
	}
	if _, err := buildInitiationWith(privateKey[:31], peerPublic, ephemeral, 1); err == nil {
		t.Fatalf("short private key must fail")
	}
}

func TestMatchResponse(t *testing.T) {
	response := make([]byte, responseSize)
	binary.LittleEndian.PutUint32(response[0:4], messageTypeResponse)
	binary.LittleEndian.PutUint32(response[8:12], 77)
	matched, cookie := matchResponse(response, 77)
	if !matched || cookie {
		t.Fatalf("handshake response not matched")
	}
	if matched, _ := matchResponse(response, 78); matched {
		t.Fatalf("foreign receiver index must not match")
	}
	cookiePacket := make([]byte, cookieSize)
	binary.LittleEndian.PutUint32(cookiePacket[0:4], messageTypeCookie)
	binary.LittleEndian.PutUint32(cookiePacket[4:8], 88)
	matched, cookie = matchResponse(cookiePacket, 88)
	if !matched || !cookie {
		t.Fatalf("cookie reply not matched")
	}
	if matched, _ := matchResponse(make([]byte, 10), 0); matched {
		t.Fatalf("short packet must not match")
	}
}

func TestBuildQuicI1(t *testing.T) {
	packet, err := buildQuicI1("cdnjs.cloudflare.com")
	if err != nil {
		t.Fatal(err)
	}
	if len(packet) != quicInitialSize {
		t.Fatalf("quic packet length = %d, want %d", len(packet), quicInitialSize)
	}
	if packet[0]&0xF0 != quicHeaderByteMask {
		t.Fatalf("unexpected first byte 0x%02x", packet[0])
	}
	if binary.BigEndian.Uint32(packet[1:5]) != quicVersion1 {
		t.Fatalf("unexpected quic version")
	}
	if packet[5] != 8 {
		t.Fatalf("dcid length = %d, want 8", packet[5])
	}
	if packet[14] != 0 || packet[15] != 0 {
		t.Fatalf("scid and token must be empty")
	}
	lengthValue := int(packet[16]&0x3F)<<8 | int(packet[17])
	if packet[16]&0xC0 != 0x40 {
		t.Fatalf("expected two-byte length varint")
	}
	if lengthValue != len(packet)-18 {
		t.Fatalf("length value = %d, want %d", lengthValue, len(packet)-18)
	}
	if _, err := buildQuicI1("  "); err == nil {
		t.Fatalf("empty sni must fail")
	}
}

func TestBuildInitiationReserved(t *testing.T) {
	privateKey := testPrivateKey()
	peerPublic := testPublicKey(t)
	ephemeral := make([]byte, 32)
	for i := range ephemeral {
		ephemeral[i] = byte(17 + i)
	}
	reserved := [3]byte{108, 125, 1}
	message, err := buildInitiationWithReserved(privateKey, peerPublic, ephemeral, 0x55667788, reserved)
	if err != nil {
		t.Fatal(err)
	}
	if message[1] != reserved[0] || message[2] != reserved[1] || message[3] != reserved[2] {
		t.Fatalf("reserved bytes not applied: % x", message[0:4])
	}
	macKey := hashParts(labelMac1, peerPublic)
	wantMac1, err := keyedHash128(macKey[:], message[:116])
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 16; i++ {
		if message[116+i] != wantMac1[i] {
			t.Fatalf("mac1 mismatch at %d", i)
		}
	}
	response := make([]byte, responseSize)
	response[0] = messageTypeResponse
	response[1], response[2], response[3] = reserved[0], reserved[1], reserved[2]
	binary.LittleEndian.PutUint32(response[8:12], 0x55667788)
	if matched, cookie := matchResponse(response, 0x55667788); !matched || cookie {
		t.Fatalf("response with reserved bytes not matched")
	}
}

func TestI1ProfilesBuild(t *testing.T) {
	profiles := defaultI1Profiles()
	if len(profiles) < 4 {
		t.Fatalf("profiles = %d, want at least 4", len(profiles))
	}
	for _, profile := range profiles {
		packet, err := profile.build()
		if err != nil {
			t.Fatalf("%s: %v", profile.name, err)
		}
		if len(packet) < 16 {
			t.Fatalf("%s: packet too short: %d", profile.name, len(packet))
		}
	}
}

func TestScanLocalEndpoint(t *testing.T) {
	server, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()
	go func() {
		buf := make([]byte, 256)
		for {
			_ = server.SetReadDeadline(time.Now().Add(2 * time.Second))
			n, addr, readErr := server.ReadFromUDP(buf)
			if readErr != nil {
				return
			}
			if n < 12 || binary.LittleEndian.Uint32(buf[0:4]) != messageTypeInitiation {
				continue
			}
			reply := make([]byte, responseSize)
			binary.LittleEndian.PutUint32(reply[0:4], messageTypeResponse)
			copy(reply[8:12], buf[4:8])
			_, _ = server.WriteToUDP(reply, addr)
		}
	}()
	privateKey := base64.StdEncoding.EncodeToString(testPrivateKey())
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	results, err := Scan(ctx, Config{
		Candidates:  []string{server.LocalAddr().String(), "127.0.0.1:1"},
		PrivateKey:  privateKey,
		TimeoutMs:   250,
		Concurrency: 4,
		Probes:      2,
	})
	if err != nil {
		t.Fatal(err)
	}
	if len(results) != 1 {
		t.Fatalf("results = %d, want 1: %+v", len(results), results)
	}
	result := results[0]
	if result.Endpoint != server.LocalAddr().String() {
		t.Fatalf("endpoint = %q, want %q", result.Endpoint, server.LocalAddr().String())
	}
	if result.Responses != 2 || result.LossPercent != 0 || result.Cookie {
		t.Fatalf("unexpected result: %+v", result)
	}
}

func TestScanRejectsInvalidConfig(t *testing.T) {
	if _, err := Scan(context.Background(), Config{}); err == nil {
		t.Fatalf("empty private key must fail")
	}
	key := base64.StdEncoding.EncodeToString(testPrivateKey())
	if _, err := Scan(context.Background(), Config{PrivateKey: key, PeerPublicKey: "bad", Candidates: []string{"127.0.0.1:1"}}); err == nil {
		t.Fatalf("invalid peer key must fail")
	}
	if _, err := Scan(context.Background(), Config{PrivateKey: "bad", Candidates: []string{"127.0.0.1:1"}}); err == nil {
		t.Fatalf("invalid base64 must fail")
	}
}
