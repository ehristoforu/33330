package baseengine

import (
	"bytes"
	"errors"
	"io"
	"net"
	"sync"
	"time"

	"golang.org/x/sys/unix"
)

func (e *Engine) readServerPrefix(remote *net.TCPConn, initial []byte, g *Group) ([]byte, int, error) {
	timeout := e.cfg.TLSTimeoutMS
	if timeout < 1200 {
		timeout = 1200
	}
	if timeout > 4500 {
		timeout = 4500
	}
	_ = remote.SetReadDeadline(time.Now().Add(time.Duration(timeout) * time.Millisecond))
	readSize := 4096
	if e.cfg.TCPToBytesLim >= 512 && e.cfg.TCPToBytesLim < readSize {
		readSize = e.cfg.TCPToBytesLim
	}
	tmp := make([]byte, readSize)
	n, err := remote.Read(tmp)
	_ = remote.SetReadDeadline(time.Time{})
	var prefix []byte
	if n > 0 {
		prefix = append([]byte(nil), tmp[:n]...)
	}
	if n > 0 {
		if code := parseHTTPStatusCode(prefix); (isHTTPRequest(initial) || isTLSClientHello(initial)) &&
			(code == 301 || code == 302 || code == 307 || code == 403 || code == 451) {
			return prefix, DetectHTTP, nil
		}
		if isTLSClientHello(initial) {
			if prefix[0] == 0x15 || prefix[0] != 0x16 {
				return prefix, DetectTLS, nil
			}
		}
	}
	if err != nil {
		var ne net.Error
		if errors.As(err, &ne) && ne.Timeout() {
			return prefix, DetectTO, err
		}
		if n > 0 {
			return prefix, 0, nil
		}
		if errors.Is(err, io.EOF) || errors.Is(err, io.ErrUnexpectedEOF) {
			return prefix, DetectTO, err
		}
		return prefix, DetectConn, err
	}
	if n == 0 {
		return nil, DetectTO, io.EOF
	}
	return prefix, 0, nil
}

func parseHTTPStatusCode(buf []byte) int {
	if len(buf) < 13 || !bytes.HasPrefix(buf, []byte("HTTP/1.")) {
		return 0
	}
	code := 0
	for i := 9; i < 12 && i < len(buf); i++ {
		if buf[i] < '0' || buf[i] > '9' {
			return 0
		}
		code = code*10 + int(buf[i]-'0')
	}
	return code
}

func (e *Engine) relay(client net.Conn, remote *net.TCPConn, prefix []byte, g *Group) {
	if len(prefix) > 0 {
		if _, err := client.Write(prefix); err != nil {
			_ = remote.Close()
			_ = client.Close()
			return
		}
	}
	restoreOnce := sync.Once{}
	restore := func() {
		if g == nil {
			return
		}
		if !g.WSSize && g.Rcvbuf <= 0 && !g.DropSack {
			return
		}
		restoreOnce.Do(func() {
			releaseHandshakeTuning(remote, g)
		})
	}
	if g != nil && (g.WSSize || g.Rcvbuf > 0 || g.DropSack) {
		time.AfterFunc(500*time.Millisecond, restore)
	}
	var once sync.Once
	closeBoth := func() {
		once.Do(func() {
			restore()
			_ = remote.Close()
			_ = client.Close()
		})
	}
	var wg sync.WaitGroup
	var txTotal, rxTotal int64
	var txErr, rxErr error
	wg.Add(2)
	go func() {
		defer wg.Done()
		txErr = copyStream(remote, client, func(n int) {
			txTotal += int64(n)
			e.stats.addTx(n)
		})
		if txErr != nil {
			closeBoth()
			return
		}
		_ = remote.CloseWrite()
	}()
	go func() {
		defer wg.Done()
		rxErr = copyRemoteToClient(client, remote, g, func(n int) {
			rxTotal += int64(n)
			e.stats.addRx(n)
		}, restore)
		if rxErr != nil {
			closeBoth()
			return
		}
		if cw, ok := client.(interface{ CloseWrite() error }); ok {
			_ = cw.CloseWrite()
		}
	}()
	wg.Wait()
	if rxTotal == 0 && txTotal > 0 {
		e.stats.zeroEOFCounter()
	}
	if rxErr != nil && rxTotal >= 15000 && rxTotal <= 17600 {
		e.stats.throttled16KB()
	}
	closeBoth()
}

func copyStream(dst, src net.Conn, onBytes func(int)) error {
	buf := make([]byte, 32*1024)
	for {
		n, rerr := src.Read(buf)
		if n > 0 {
			if _, werr := dst.Write(buf[:n]); werr != nil {
				return werr
			}
			if onBytes != nil {
				onBytes(n)
			}
		}
		if rerr != nil {
			if rerr == io.EOF {
				return nil
			}
			return rerr
		}
	}
}

func copyRemoteToClient(dst net.Conn, src *net.TCPConn, g *Group, onBytes func(int), onRestore func()) error {
	buf := make([]byte, 32*1024)
	total := 0
	restored := g == nil || (g.Rcvbuf <= 0 && !g.WSSize && !g.DropSack)
	for {
		n, rerr := src.Read(buf)
		if n > 0 {
			if _, werr := dst.Write(buf[:n]); werr != nil {
				return werr
			}
			if onBytes != nil {
				onBytes(n)
			}
			total += n
			if !restored && total >= 20480 && onRestore != nil {
				onRestore()
				restored = true
			}
		}
		if rerr != nil {
			if rerr == io.EOF {
				return nil
			}
			return rerr
		}
	}
}

func restoreRcvbuf(c *net.TCPConn, size int) {
	if size <= 0 {
		return
	}
	raw, err := c.SyscallConn()
	if err != nil {
		return
	}
	_ = raw.Control(func(fd uintptr) {
		_ = unix.SetsockoptInt(int(fd), unix.SOL_SOCKET, unix.SO_RCVBUF, size)
	})
}
