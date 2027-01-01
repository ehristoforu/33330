package wgmode

import (
	"context"
	"crypto/tls"
	"fmt"
	"net"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/pion/dtls/v3/pkg/crypto/selfsign"
)

func Keepalive(ctx context.Context, dtlsConn net.Conn) {
	for {
		select {
		case <-ctx.Done():
			return
		case <-time.After(15 * time.Second):
		}
		n := 25 + randIntn(20)
		pkt := make([]byte, n)
		for i := range pkt {
			pkt[i] = 0xFF
		}
		randRead(pkt[1:])
		_ = dtlsConn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		_, _ = dtlsConn.Write(pkt)
	}
}

func ProxyLocal(ctx context.Context, dtlsConn net.Conn, listenAddr string) error {
	lconf := net.ListenConfig{Control: func(_, _ string, c syscall.RawConn) error {
		var serr error
		if err := c.Control(func(fd uintptr) {
			serr = syscall.SetsockoptInt(int(fd), syscall.SOL_SOCKET, syscall.SO_REUSEADDR, 1)
		}); err != nil {
			return err
		}
		return serr
	}}
	pc, err := lconf.ListenPacket(ctx, "udp", listenAddr)
	if err != nil {
		return err
	}
	lc := pc.(*net.UDPConn)
	defer lc.Close()
	fmt.Printf("STAGE|wg|relay|%s\n", listenAddr)
	go Keepalive(ctx, dtlsConn)
	var up, down atomic.Int64
	go func() {
		t := time.NewTicker(10 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				fmt.Printf("STAGE|wg|relay up=%d down=%d\n", up.Load(), down.Load())
			}
		}
	}()
	errCh := make(chan error, 2)
	var peer atomic.Pointer[net.UDPAddr]
	go func() {
		buf := make([]byte, 65536)
		for {
			n, addr, err := lc.ReadFromUDP(buf)
			if err != nil {
				errCh <- err
				return
			}
			peer.Store(addr)
			_ = dtlsConn.SetWriteDeadline(time.Now().Add(10 * time.Second))
			if _, err := dtlsConn.Write(buf[:n]); err != nil {
				errCh <- err
				return
			}
			up.Add(int64(n))
		}
	}()
	go func() {
		buf := make([]byte, 65536)
		for {
			_ = dtlsConn.SetReadDeadline(time.Now().Add(35 * time.Second))
			n, err := dtlsConn.Read(buf)
			if err != nil {
				if ne, ok := err.(net.Error); ok && ne.Timeout() {
					continue
				}
				errCh <- err
				return
			}
			if n == 1 && buf[0] == 0xFF {
				continue
			}
			dst := peer.Load()
			if dst == nil {
				continue
			}
			if _, err := lc.WriteToUDP(buf[:n], dst); err != nil {
				errCh <- err
				return
			}
			down.Add(int64(n))
		}
	}()
	select {
	case <-ctx.Done():
		return nil
	case err := <-errCh:
		return err
	}
}

func SelfSignedServerCert() (tls.Certificate, error) { return selfsign.GenerateSelfSigned() }
