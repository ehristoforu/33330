package baseengine

import (
	"io"
	"net"
	"net/netip"
	"time"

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

func writeRaw(c *net.TCPConn, data []byte) error {
	if len(data) == 0 {
		return nil
	}
	for len(data) > 0 {
		n, err := c.Write(data)
		if n > 0 {
			data = data[n:]
		}
		if err != nil {
			return err
		}
		if n == 0 {
			return io.ErrShortWrite
		}
	}
	return nil
}

func writeRawFlags(c *net.TCPConn, data []byte, flags int) error {
	if len(data) == 0 {
		return nil
	}
	raw, err := c.SyscallConn()
	if err != nil {
		return err
	}
	off := 0
	for off < len(data) {
		var sent int
		var sendErr error
		done := false
		writeErr := raw.Write(func(fd uintptr) bool {
			n, e := unix.SendmsgN(int(fd), data[off:], nil, nil, flags)
			if e == unix.EAGAIN || e == unix.EWOULDBLOCK {
				return false
			}
			sent = n
			sendErr = e
			done = true
			return true
		})
		if writeErr != nil {
			return writeErr
		}
		if !done {
			continue
		}
		if sendErr != nil {
			return sendErr
		}
		if sent <= 0 {
			return io.ErrShortWrite
		}
		off += sent
	}
	return nil
}

func sendOOB(c *net.TCPConn, buf []byte, lp int, pos int, oobChar byte) (int, error) {
	if pos >= len(buf) || pos-lp < 0 {
		return 0, io.ErrUnexpectedEOF
	}
	chunk := len(buf)
	if pos+1 < chunk {
		chunk = pos + 1
	}
	tmp := make([]byte, chunk-lp)
	copy(tmp, buf[lp:chunk])
	if len(tmp) > 0 {
		tmp[len(tmp)-1] = oobChar
	}
	if err := writeRawFlags(c, tmp, unix.MSG_OOB); err != nil {
		return 0, err
	}
	return pos - lp, nil
}

func waitNotSent(c *net.TCPConn, maxWait time.Duration) {
	fd := int(closeSockRaw(c))
	if fd == 0 {
		return
	}
	deadline := time.Now().Add(maxWait)
	for {
		info, err := unix.GetsockoptTCPInfo(fd, unix.IPPROTO_TCP, unix.TCP_INFO)
		if err != nil || info.State != 1 {
			return
		}
		if info.Notsent_bytes == 0 {
			return
		}
		if time.Now().After(deadline) {
			return
		}
		time.Sleep(200 * time.Microsecond)
	}
}

func sendFakeChunk(c *net.TCPConn, fake []byte, original []byte, chunkLen int, ttl int, restoreTTL int) error {
	if chunkLen <= 0 {
		return nil
	}
	if ttl > 0 {
		_ = setSocketTTL(c, ttl)
	}
	mem, err := unix.Mmap(-1, 0, chunkLen, unix.PROT_READ|unix.PROT_WRITE, unix.MAP_PRIVATE|unix.MAP_ANONYMOUS)
	if err != nil {
		if restoreTTL > 0 {
			_ = setSocketTTL(c, restoreTTL)
		}
		return err
	}
	unmapped := false
	unmap := func() {
		if !unmapped {
			unmapped = true
			_ = unix.Munmap(mem)
		}
	}
	defer func() {
		unmap()
		if restoreTTL > 0 {
			_ = setSocketTTL(c, restoreTTL)
		}
	}()
	copy(mem, fake)
	var fds [2]int
	if err := unix.Pipe2(fds[:], unix.O_CLOEXEC); err != nil {
		return err
	}
	pipeOpen := true
	closePipe := func() {
		if pipeOpen {
			pipeOpen = false
			_ = unix.Close(fds[0])
			_ = unix.Close(fds[1])
		}
	}
	defer closePipe()
	iov := []unix.Iovec{{Base: &mem[0]}}
	iov[0].SetLen(chunkLen)
	n, err := unix.Vmsplice(fds[1], iov, unix.SPLICE_F_GIFT)
	if err != nil || n <= 0 {
		if err == nil {
			err = io.ErrShortWrite
		}
		return err
	}
	sockFD := int(closeSockRaw(c))
	if sockFD == 0 {
		return unix.EBADF
	}
	sent := 0
	deadline := time.Now().Add(50 * time.Millisecond)
	for sent < chunkLen {
		m, serr := unix.Splice(fds[0], nil, sockFD, nil, chunkLen-sent, 0)
		if m > 0 {
			sent += int(m)
			continue
		}
		if serr == unix.EAGAIN || serr == unix.EWOULDBLOCK {
			if time.Now().After(deadline) {
				break
			}
			_, _ = unix.Poll([]unix.PollFd{{Fd: int32(sockFD), Events: unix.POLLOUT}}, 2)
			continue
		}
		if serr != nil {
			return serr
		}
		break
	}
	if sent < chunkLen {
		return io.ErrShortWrite
	}
	closePipe()
	waitNotSent(c, 30*time.Millisecond)
	origLen := len(original)
	if origLen > chunkLen {
		origLen = chunkLen
	}
	copy(mem[:origLen], original[:origLen])
	return nil
}

func (e *Engine) fakeTTL(g *Group, dst netip.Addr, isUDP bool) int {
	if isUDP {
		if g.UDPTTL == 0 {
			return 0
		}
		if g.UDPTTL > 0 && g.AutoTTLDelta <= 0 {
			return g.UDPTTL
		}
	}
	return e.autoTTL.ttlFor(dst, g, isUDP)
}
