package warpscan

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"hash"
	"net"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/blake2s"
	"golang.org/x/crypto/chacha20poly1305"
	"golang.org/x/crypto/curve25519"
)

const (
	defaultPeerPublicKey  = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
	messageTypeInitiation = 1
	messageTypeResponse   = 2
	messageTypeCookie     = 3
	initiationSize        = 148
	responseSize          = 92
	cookieSize            = 64
	defaultTimeoutMs      = 700
	maxTimeoutMs          = 5000
	maxConcurrency        = 128
	maxProbes             = 5
)

var (
	construction = []byte("Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s")
	identifier   = []byte("WireGuard v1 zx2c4 Jason@zx2c4.com")
	labelMac1    = []byte("mac1----")
	zeroNonce    = make([]byte, chacha20poly1305.NonceSize)
)

type Config struct {
	Candidates    []string `json:"candidates"`
	PrivateKey    string   `json:"privateKey"`
	PeerPublicKey string   `json:"peerPublicKey,omitempty"`
	TimeoutMs     int      `json:"timeoutMs"`
	Concurrency   int      `json:"concurrency"`
	Probes        int      `json:"probes"`
	JunkCount     int      `json:"junkCount"`
	JunkMin       int      `json:"junkMin"`
	JunkMax       int      `json:"junkMax"`
}

type Result struct {
	Endpoint    string `json:"endpoint"`
	Host        string `json:"host"`
	Port        int    `json:"port"`
	AvgRttMs    int64  `json:"avgRttMs"`
	MinRttMs    int64  `json:"minRttMs"`
	LossPercent int    `json:"lossPercent"`
	Responses   int    `json:"responses"`
	Probes      int    `json:"probes"`
	Cookie      bool   `json:"cookie"`
}

func Scan(ctx context.Context, cfg Config) ([]Result, error) {
	privateKey, err := decodeKey(cfg.PrivateKey, "privateKey")
	if err != nil {
		return nil, err
	}
	peerRaw := strings.TrimSpace(cfg.PeerPublicKey)
	if peerRaw == "" {
		peerRaw = defaultPeerPublicKey
	}
	peerPublicKey, err := decodeKey(peerRaw, "peerPublicKey")
	if err != nil {
		return nil, err
	}
	candidates := uniqueCandidates(cfg.Candidates)
	if len(candidates) == 0 {
		return nil, errors.New("empty candidate list")
	}
	timeout := time.Duration(clamp(cfg.TimeoutMs, defaultTimeoutMs, 100, maxTimeoutMs)) * time.Millisecond
	concurrency := clamp(cfg.Concurrency, 48, 1, maxConcurrency)
	if concurrency > len(candidates) {
		concurrency = len(candidates)
	}
	probes := clamp(cfg.Probes, 2, 1, maxProbes)
	junkCount := clamp(cfg.JunkCount, 0, 0, 32)
	junkMin := clamp(cfg.JunkMin, 0, 0, 1200)
	junkMax := clamp(cfg.JunkMax, junkMin, junkMin, 1400)
	sem := make(chan struct{}, concurrency)
	results := make(chan Result, len(candidates))
	var wg sync.WaitGroup
	for _, candidate := range candidates {
		wg.Add(1)
		go func(endpoint string) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
			case <-ctx.Done():
				return
			}
			defer func() { <-sem }()
			i1, _ := buildQuicI1(randomSNI())
			if result, ok := probeEndpoint(ctx, endpoint, privateKey, peerPublicKey, timeout, probes, i1, junkCount, junkMin, junkMax); ok {
				results <- result
			}
		}(candidate)
	}
	go func() {
		wg.Wait()
		close(results)
	}()
	out := make([]Result, 0, len(candidates))
	for result := range results {
		out = append(out, result)
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].LossPercent != out[j].LossPercent {
			return out[i].LossPercent < out[j].LossPercent
		}
		if out[i].AvgRttMs != out[j].AvgRttMs {
			return out[i].AvgRttMs < out[j].AvgRttMs
		}
		return out[i].Endpoint < out[j].Endpoint
	})
	return out, nil
}

func probeEndpoint(
	ctx context.Context,
	endpoint string,
	privateKey []byte,
	peerPublicKey []byte,
	timeout time.Duration,
	probes int,
	i1 []byte,
	junkCount int,
	junkMin int,
	junkMax int,
) (Result, bool) {
	host, portRaw, err := net.SplitHostPort(strings.TrimSpace(endpoint))
	if err != nil {
		return Result{}, false
	}
	port, err := strconv.Atoi(portRaw)
	if err != nil || port < 1 || port > 65535 || strings.TrimSpace(host) == "" {
		return Result{}, false
	}
	dialer := net.Dialer{Timeout: timeout}
	conn, err := dialer.DialContext(ctx, "udp", net.JoinHostPort(host, portRaw))
	if err != nil {
		return Result{}, false
	}
	defer conn.Close()
	if deadline, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(deadline)
	}
	if len(i1) > 0 {
		if _, err := conn.Write(i1); err != nil {
			return Result{}, false
		}
	}
	if junkCount > 0 {
		sendJunk(conn, junkCount, junkMin, junkMax)
	}
	if len(i1) > 0 || junkCount > 0 {
		select {
		case <-ctx.Done():
			return Result{}, false
		case <-time.After(12 * time.Millisecond):
		}
	}
	var totalRtt int64
	var minRtt int64
	responses := 0
	cookie := false
	buf := make([]byte, 512)
	for i := 0; i < probes; i++ {
		if ctx.Err() != nil {
			break
		}
		senderIndex, err := randomUint32()
		if err != nil {
			break
		}
		message, err := buildInitiation(privateKey, peerPublicKey, senderIndex)
		if err != nil {
			break
		}
		started := time.Now()
		if _, err := conn.Write(message); err != nil {
			continue
		}
		_ = conn.SetReadDeadline(started.Add(timeout))
		for {
			n, readErr := conn.Read(buf)
			if readErr != nil {
				break
			}
			matched, isCookie := matchResponse(buf[:n], senderIndex)
			if !matched {
				continue
			}
			rtt := time.Since(started).Milliseconds()
			if rtt < 0 {
				rtt = 0
			}
			totalRtt += rtt
			if responses == 0 || rtt < minRtt {
				minRtt = rtt
			}
			responses++
			if isCookie {
				cookie = true
			}
			break
		}
	}
	if responses == 0 {
		return Result{}, false
	}
	return Result{
		Endpoint:    net.JoinHostPort(host, portRaw),
		Host:        host,
		Port:        port,
		AvgRttMs:    totalRtt / int64(responses),
		MinRttMs:    minRtt,
		LossPercent: (probes - responses) * 100 / probes,
		Responses:   responses,
		Probes:      probes,
		Cookie:      cookie,
	}, true
}

func matchResponse(packet []byte, senderIndex uint32) (bool, bool) {
	if len(packet) < 4 {
		return false, false
	}
	kind := binary.LittleEndian.Uint32(packet[:4])
	switch {
	case kind == messageTypeResponse && len(packet) >= responseSize:
		if binary.LittleEndian.Uint32(packet[8:12]) != senderIndex {
			return false, false
		}
		return true, false
	case kind == messageTypeCookie && len(packet) >= cookieSize:
		if binary.LittleEndian.Uint32(packet[4:8]) != senderIndex {
			return false, false
		}
		return true, true
	default:
		return false, false
	}
}

func sendJunk(conn net.Conn, count int, minSize int, maxSize int) {
	for i := 0; i < count; i++ {
		size := minSize
		if maxSize > minSize {
			offset, err := randomUint32()
			if err == nil {
				size += int(offset % uint32(maxSize-minSize+1))
			}
		}
		if size <= 0 {
			continue
		}
		packet := make([]byte, size)
		if _, err := rand.Read(packet); err != nil {
			continue
		}
		if _, err := conn.Write(packet); err != nil {
			return
		}
	}
}

func buildInitiation(privateKey []byte, peerPublicKey []byte, senderIndex uint32) ([]byte, error) {
	ephemeralPrivate := make([]byte, 32)
	if _, err := rand.Read(ephemeralPrivate); err != nil {
		return nil, err
	}
	return buildInitiationWith(privateKey, peerPublicKey, ephemeralPrivate, senderIndex)
}

func buildInitiationWith(privateKey []byte, peerPublicKey []byte, ephemeralPrivate []byte, senderIndex uint32) ([]byte, error) {
	staticPublic, err := curve25519.X25519(privateKey, curve25519.Basepoint)
	if err != nil {
		return nil, err
	}
	ephemeralPublic, err := curve25519.X25519(ephemeralPrivate, curve25519.Basepoint)
	if err != nil {
		return nil, err
	}
	chainingKey := hashParts(construction)
	handshakeHash := hashParts(chainingKey[:], identifier)
	handshakeHash = hashParts(handshakeHash[:], peerPublicKey)
	chainingKey = kdf1(chainingKey[:], ephemeralPublic)
	handshakeHash = hashParts(handshakeHash[:], ephemeralPublic)
	es, err := curve25519.X25519(ephemeralPrivate, peerPublicKey)
	if err != nil {
		return nil, err
	}
	chainingKey, key := kdf2(chainingKey[:], es)
	encryptedStatic, err := aeadSeal(key[:], staticPublic, handshakeHash[:])
	if err != nil {
		return nil, err
	}
	handshakeHash = hashParts(handshakeHash[:], encryptedStatic)
	ss, err := curve25519.X25519(privateKey, peerPublicKey)
	if err != nil {
		return nil, err
	}
	_, key = kdf2(chainingKey[:], ss)
	encryptedTimestamp, err := aeadSeal(key[:], tai64n(), handshakeHash[:])
	if err != nil {
		return nil, err
	}
	message := make([]byte, initiationSize)
	binary.LittleEndian.PutUint32(message[0:4], messageTypeInitiation)
	binary.LittleEndian.PutUint32(message[4:8], senderIndex)
	copy(message[8:40], ephemeralPublic)
	copy(message[40:88], encryptedStatic)
	copy(message[88:116], encryptedTimestamp)
	macKey := hashParts(labelMac1, peerPublicKey)
	mac1, err := keyedHash128(macKey[:], message[:116])
	if err != nil {
		return nil, err
	}
	copy(message[116:132], mac1)
	return message, nil
}

func tai64n() []byte {
	now := time.Now()
	out := make([]byte, 12)
	const tai64Epoch = uint64(0x400000000000000a)
	binary.BigEndian.PutUint64(out[0:8], tai64Epoch+uint64(now.Unix()))
	binary.BigEndian.PutUint32(out[8:12], uint32(now.Nanosecond()))
	return out
}

func kdf1(chainingKey []byte, input []byte) [32]byte {
	prk := hmacSum(chainingKey, input)
	return hmacSum(prk[:], []byte{1})
}

func kdf2(chainingKey []byte, input []byte) ([32]byte, [32]byte) {
	prk := hmacSum(chainingKey, input)
	first := hmacSum(prk[:], []byte{1})
	secondInput := append(append([]byte{}, first[:]...), 2)
	second := hmacSum(prk[:], secondInput)
	return first, second
}

func hmacSum(key []byte, data []byte) [32]byte {
	mac := hmac.New(func() hash.Hash {
		h, err := blake2s.New256(nil)
		if err != nil {
			panic(err)
		}
		return h
	}, key)
	_, _ = mac.Write(data)
	var out [32]byte
	copy(out[:], mac.Sum(nil))
	return out
}

func hashParts(parts ...[]byte) [32]byte {
	h, err := blake2s.New256(nil)
	if err != nil {
		panic(err)
	}
	for _, part := range parts {
		_, _ = h.Write(part)
	}
	var out [32]byte
	copy(out[:], h.Sum(nil))
	return out
}

func keyedHash128(key []byte, data []byte) ([]byte, error) {
	h, err := blake2s.New128(key)
	if err != nil {
		return nil, err
	}
	_, _ = h.Write(data)
	return h.Sum(nil), nil
}

func aeadSeal(key []byte, plaintext []byte, additionalData []byte) ([]byte, error) {
	aead, err := chacha20poly1305.New(key)
	if err != nil {
		return nil, err
	}
	return aead.Seal(nil, zeroNonce, plaintext, additionalData), nil
}

func decodeKey(raw string, name string) ([]byte, error) {
	clean := strings.TrimSpace(raw)
	if clean == "" {
		return nil, fmt.Errorf("%s is empty", name)
	}
	key, err := base64.StdEncoding.DecodeString(clean)
	if err != nil {
		return nil, fmt.Errorf("%s is not valid base64: %w", name, err)
	}
	if len(key) != 32 {
		return nil, fmt.Errorf("%s must be 32 bytes", name)
	}
	return key, nil
}

func uniqueCandidates(raw []string) []string {
	seen := make(map[string]struct{}, len(raw))
	out := make([]string, 0, len(raw))
	for _, item := range raw {
		clean := strings.TrimSpace(item)
		if clean == "" {
			continue
		}
		if _, exists := seen[clean]; exists {
			continue
		}
		seen[clean] = struct{}{}
		out = append(out, clean)
	}
	return out
}

func randomUint32() (uint32, error) {
	var buf [4]byte
	if _, err := rand.Read(buf[:]); err != nil {
		return 0, err
	}
	return binary.LittleEndian.Uint32(buf[:]), nil
}

func clamp(value int, fallback int, minValue int, maxValue int) int {
	if value == 0 {
		value = fallback
	}
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}
