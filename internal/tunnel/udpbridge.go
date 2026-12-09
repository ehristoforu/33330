package tunnel

import (
	"context"
	"net"
	"sync"
	"syscall"
)

type UDPBridge struct {
	conn *net.UDPConn
	mu   sync.RWMutex
	peer *net.UDPAddr
}

func ListenUDPBridge(addr string) (*UDPBridge, error) {
	lconf := net.ListenConfig{Control: func(_, _ string, c syscall.RawConn) error {
		var serr error
		if err := c.Control(func(fd uintptr) {
			serr = syscall.SetsockoptInt(int(fd), syscall.SOL_SOCKET, syscall.SO_REUSEADDR, 1)
		}); err != nil {
			return err
		}
		return serr
	}}
	pc, err := lconf.ListenPacket(context.Background(), "udp", addr)
	if err != nil {
		return nil, err
	}
	return &UDPBridge{conn: pc.(*net.UDPConn)}, nil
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
