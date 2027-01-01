package baseengine

import (
	"net"

	"golang.org/x/sys/unix"
)

func configureSocket(fd int, g *Group) {
	_ = unix.SetsockoptInt(fd, unix.IPPROTO_TCP, unix.TCP_NODELAY, 1)
	if g.Rcvbuf > 0 {
		_ = unix.SetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_RCVBUF, g.Rcvbuf)
	}
	if g.MSS > 0 {
		_ = unix.SetsockoptInt(fd, unix.IPPROTO_TCP, unix.TCP_MAXSEG, g.MSS)
	}
	if g.DropSack {
		attachDropSack(fd)
	}
}

func applyPostConnectTuning(c *net.TCPConn, g *Group, port int) {
	if c == nil || g == nil || !g.WSSize || port != 443 {
		return
	}
	clamp := g.WSSizeClamp
	if clamp <= 0 {
		clamp = 4096
	}
	clamp = clampInt(clamp, 512, 65536)
	raw, err := c.SyscallConn()
	if err != nil {
		return
	}
	_ = raw.Control(func(fd uintptr) {
		_ = unix.SetsockoptInt(int(fd), unix.IPPROTO_TCP, unix.TCP_WINDOW_CLAMP, clamp)
	})
}

func releaseHandshakeTuning(c *net.TCPConn, g *Group) {
	if c == nil || g == nil {
		return
	}
	if g.Rcvbuf > 0 {
		restoreRcvbuf(c, g.RcvbufRestore)
	}
	if g.WSSize {
		restoreClamp := g.WSSizeRestore
		if restoreClamp <= 0 {
			restoreClamp = 2097152
		}
		rcv := g.RcvbufRestore
		if rcv <= 0 {
			rcv = 524288
		}
		rcv = clampInt(rcv, 65536, 4194304)
		restoreClamp = clampInt(restoreClamp, 65536, 4194304)
		if restoreClamp < 2097152 {
			restoreClamp = 2097152
		}
		if restoreClamp < rcv {
			restoreClamp = rcv
		}
		raw, err := c.SyscallConn()
		if err == nil {
			_ = raw.Control(func(fd uintptr) {
				_ = unix.SetsockoptInt(int(fd), unix.IPPROTO_TCP, unix.TCP_WINDOW_CLAMP, restoreClamp)
			})
		}
	}
	if g.DropSack {
		detachDropSack(c)
	}
}

func attachDropSack(fd int) {
	filter := []unix.SockFilter{
		{Code: 0x30, K: 0x0000000c},
		{Code: 0x74, K: 0x00000004},
		{Code: 0x35, Jf: 3, K: 0x0000000b},
		{Code: 0x30, K: 0x00000022},
		{Code: 0x15, Jf: 1, K: 0x00000005},
		{Code: 0x06, K: 0},
		{Code: 0x06, K: 0x00040000},
	}
	prog := unix.SockFprog{Len: uint16(len(filter)), Filter: &filter[0]}
	_ = unix.SetsockoptSockFprog(fd, unix.SOL_SOCKET, unix.SO_ATTACH_FILTER, &prog)
}

func detachDropSack(c *net.TCPConn) {
	raw, err := c.SyscallConn()
	if err != nil {
		return
	}
	_ = raw.Control(func(fd uintptr) {
		_ = unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_DETACH_FILTER, 0)
	})
}

func setSocketTTL(c *net.TCPConn, ttl int) error {
	if ttl <= 0 || ttl > 255 {
		return nil
	}
	raw, err := c.SyscallConn()
	if err != nil {
		return err
	}
	var setErr error
	ctlErr := raw.Control(func(fd uintptr) {
		setErr = setTTLFD(int(fd), ttl)
	})
	if ctlErr != nil {
		return ctlErr
	}
	return setErr
}

func setTTLFD(fd int, ttl int) error {
	err4 := unix.SetsockoptInt(fd, unix.IPPROTO_IP, unix.IP_TTL, ttl)
	err6 := unix.SetsockoptInt(fd, unix.IPPROTO_IPV6, unix.IPV6_UNICAST_HOPS, ttl)
	if err4 == nil || err6 == nil {
		return nil
	}
	return err4
}

func closeSockRaw(c *net.TCPConn) uintptr {
	raw, err := c.SyscallConn()
	if err != nil {
		return 0
	}
	var fd uintptr
	_ = raw.Control(func(f uintptr) {
		fd = f
	})
	return fd
}
