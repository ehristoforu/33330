package warpscan

import (
	"context"
	"crypto/rand"
	"encoding/binary"
	"net"
	"strconv"
	"strings"
	"time"

	"golang.org/x/crypto/chacha20poly1305"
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

func probeEndpoint(
	ctx context.Context,
	endpoint string,
	privateKey []byte,
	peerPublicKey []byte,
	reserved [3]byte,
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
		message, err := buildInitiation(privateKey, peerPublicKey, senderIndex, reserved)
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
	switch {
	case packet[0] == messageTypeResponse && len(packet) >= responseSize:
		if binary.LittleEndian.Uint32(packet[8:12]) != senderIndex {
			return false, false
		}
		return true, false
	case packet[0] == messageTypeCookie && len(packet) >= cookieSize:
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
