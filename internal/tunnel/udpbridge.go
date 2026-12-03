package tunnel

import (
	"net"
	"sync"
)

// UDPBridge lets the Android VpnService pump IP packets to the Go core without
// SCM_RIGHTS. The Kotlin side owns the TUN fd and forwards raw packets over
// loopback UDP.
type UDPBridge struct {
	conn *net.UDPConn
	mu   sync.RWMutex
	peer *net.UDPAddr
}

func ListenUDPBridge(addr string) (*UDPBridge, error) {
	ua, err := net.ResolveUDPAddr("udp", addr)
	if err != nil {
		return nil, err
	}
	c, err := net.ListenUDP("udp", ua)
	if err != nil {
		return nil, err
	}
	return &UDPBridge{conn: c}, nil
}

func (u *UDPBridge) ReadPacket(b []byte) (int, error) {
	for {
		n, addr, err := u.conn.ReadFromUDP(b)
		if err != nil {
			return 0, err
		}
		u.mu.Lock()
		u.peer = addr
		u.mu.Unlock()
		if n > 0 {
			return n, nil
		}
	}
}

func (u *UDPBridge) WritePacket(b []byte) (int, error) {
	u.mu.RLock()
	peer := u.peer
	u.mu.RUnlock()
	if peer == nil {
		return len(b), nil
	}
	return u.conn.WriteToUDP(b, peer)
}

func (u *UDPBridge) Close() error { return u.conn.Close() }
