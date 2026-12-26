package awgmode

import (
	"encoding/json"
	"net"
	"os"
	"strings"
	"sync"
	"time"

	"golang.org/x/sys/unix"
)

const (
	Phase0Standard     = 0
	Phase1STUNBurst    = 1
	Phase2HTTP2TCPSlot = 2

	Phase0TimeoutMS = 800
	Phase1TimeoutMS = 2000
	phaseCacheLimit = 32
)

type PhaseDecision struct {
	Phase       int
	DecoyCount  int
	DecoyTTL    int
	FreshSocket bool
}

func SelectWarpPhase(elapsedMS int64, cachedPhase int, seed uint64) PhaseDecision {
	if elapsedMS >= Phase1TimeoutMS {
		return PhaseDecision{Phase: Phase2HTTP2TCPSlot, FreshSocket: true}
	}
	if cachedPhase >= Phase1STUNBurst || elapsedMS >= Phase0TimeoutMS {
		count := 6 + int(seed%4)
		ttl := 3 + int((seed>>4)&1)
		return PhaseDecision{Phase: Phase1STUNBurst, DecoyCount: count, DecoyTTL: ttl, FreshSocket: true}
	}
	return PhaseDecision{Phase: Phase0Standard}
}

func BuildPhase1DecoyBurst(decoyCount int, seed uint64) [][]byte {
	if decoyCount < 6 {
		decoyCount = 6
	}
	if decoyCount > 9 {
		decoyCount = 9
	}
	out := make([][]byte, 0, decoyCount)
	for i := 0; i < decoyCount; i++ {
		step := seed + uint64(i)*0x9E3779B97F4A7C15
		ragged := 64 + int((step>>8)%460)
		out = append(out, buildStunDecoy(step, ragged))
	}
	return out
}

func SendPhase1DecoyBurst(endpoint string, decoyCount int, seed uint64) error {
	return SendPhase1DecoyBurstWithTTL(endpoint, decoyCount, 3, seed)
}

func SendPhase1DecoyBurstWithTTL(endpoint string, decoyCount, ttl int, seed uint64) error {
	conn, err := net.DialTimeout("udp", endpoint, 500*time.Millisecond)
	if err != nil {
		return err
	}
	defer conn.Close()
	if uc, ok := conn.(*net.UDPConn); ok {
		if rc, rerr := uc.SyscallConn(); rerr == nil {
			_ = rc.Control(func(fd uintptr) {
				protectSocket(int(fd))
				if ttl >= 1 && ttl <= 16 {
					_ = unix.SetsockoptInt(int(fd), unix.IPPROTO_IP, unix.IP_TTL, ttl)
				}
			})
		}
	}
	_ = conn.SetWriteDeadline(time.Now().Add(500 * time.Millisecond))
	for _, pkt := range BuildPhase1DecoyBurst(decoyCount, seed) {
		if _, err := conn.Write(pkt); err != nil {
			return err
		}
	}
	return nil
}

type PhaseCache struct {
	mu     sync.Mutex
	phases map[string]int
}

func NewPhaseCache() *PhaseCache {
	return &PhaseCache{phases: make(map[string]int)}
}

func (c *PhaseCache) Get(networkKey string) int {
	key := normalizePhaseKey(networkKey)
	if key == "" {
		return Phase0Standard
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.phases[key]
}

func (c *PhaseCache) Record(networkKey string, phase int) {
	key := normalizePhaseKey(networkKey)
	if key == "" {
		return
	}
	if phase < Phase0Standard || phase > Phase2HTTP2TCPSlot {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.phases) >= phaseCacheLimit {
		for existing := range c.phases {
			delete(c.phases, existing)
			if len(c.phases) < phaseCacheLimit/2 {
				break
			}
		}
	}
	c.phases[key] = phase
}

func (c *PhaseCache) Clear() {
	c.mu.Lock()
	c.phases = make(map[string]int)
	c.mu.Unlock()
}

func normalizePhaseKey(raw string) string {
	return strings.ToLower(strings.TrimSpace(raw))
}

func (c *PhaseCache) LoadFile(path string) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	var stored map[string]int
	if err := json.Unmarshal(raw, &stored); err != nil {
		return err
	}
	c.mu.Lock()
	c.phases = make(map[string]int, len(stored))
	for k, v := range stored {
		if nk := normalizePhaseKey(k); nk != "" && v >= Phase0Standard && v <= Phase2HTTP2TCPSlot {
			c.phases[nk] = v
		}
	}
	c.mu.Unlock()
	return nil
}

func (c *PhaseCache) SaveFile(path string) error {
	c.mu.Lock()
	raw, err := json.Marshal(c.phases)
	c.mu.Unlock()
	if err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}
