//go:build linux

package torvpn

import (
	"bufio"
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"
	"unsafe"
)

// E2E-проверка плоскости данных на настоящем Linux TUN:
// пакет из ядра → TUN → gVisor → torProxy → «Tor» → обратно.
// Запуск: unshare -Urn go test ./internal/torvpn -run TestE2ETun -v
func TestE2ETun(t *testing.T) {
	if os.Getenv("UNITT_E2E") != "1" {
		t.Skip("нужен TUN и netns: UNITT_E2E=1 unshare -Urn go test ./internal/torvpn -run TestE2ETun")
	}
	if _, err := os.Stat("/dev/net/tun"); err != nil {
		t.Skip("нет /dev/net/tun")
	}
	sh(t, "ip", "link", "set", "lo", "up")
	tunFile, err := openTun("unitt-e2e")
	if err != nil {
		t.Skipf("TUN недоступен: %v", err)
	}
	defer tunFile.Close()
	sh(t, "ip", "link", "set", "unitt-e2e", "up")
	sh(t, "ip", "addr", "add", "198.18.0.1/32", "dev", "unitt-e2e")
	sh(t, "ip", "route", "add", "198.18.0.0/24", "dev", "unitt-e2e")
	sh(t, "ip", "route", "add", "203.0.113.7/32", "dev", "unitt-e2e")

	var gotDest []string
	var mu sync.Mutex
	socksAddr := fakeTorSink(t, func(host string, port int) {
		mu.Lock()
		gotDest = append(gotDest, fmt.Sprintf("%s:%d", host, port))
		mu.Unlock()
	})

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	done := make(chan error, 1)
	go func() { done <- Run(ctx, tunFile, socksAddr, "198.18.0.2:53", 8500) }()
	time.Sleep(1500 * time.Millisecond)

	// 1. TCP через туннель: SYN уходит в TUN, дальше — наш Dialer и «Tor».
	conn, err := net.DialTimeout("tcp", "203.0.113.7:80", 15*time.Second)
	if err != nil {
		t.Fatalf("нет TCP через TUN: %v", err)
	}
	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))
	if _, err := conn.Write([]byte("GET / HTTP/1.0\r\n\r\n")); err != nil {
		t.Fatalf("write: %v", err)
	}
	line, err := bufio.NewReader(conn).ReadString('\n')
	if err != nil {
		t.Fatalf("read: %v", err)
	}
	conn.Close()
	if !strings.Contains(line, "200") {
		t.Fatalf("ответ = %q", line)
	}
	mu.Lock()
	dest := append([]string(nil), gotDest...)
	mu.Unlock()
	if len(dest) == 0 || !strings.Contains(strings.Join(dest, " "), "203.0.113.7:80") {
		t.Fatalf("Tor получил %v", dest)
	}

	// 2. DNS через туннель: UDP 53 должен получить ответ.
	pc, err := net.DialTimeout("udp", "198.18.0.2:53", 5*time.Second)
	if err != nil {
		t.Fatalf("udp: %v", err)
	}
	defer pc.Close()
	_ = pc.SetDeadline(time.Now().Add(20 * time.Second))
	if _, err := pc.Write(dnsQueryExample()); err != nil {
		t.Fatalf("dns write: %v", err)
	}
	buf := make([]byte, 1500)
	n, err := pc.Read(buf)
	if err != nil {
		t.Fatalf("DNS через TUN не ответил: %v", err)
	}
	if n < 12 || buf[2]&0x80 == 0 {
		t.Fatalf("не DNS-ответ: % x", buf[:n])
	}
	t.Logf("DNS ok: qname=%s rcode=%d", dnsQName(buf[:n]), answerRCode(buf[:n]))

	cancel()
	select {
	case err := <-done:
		if err != nil {
			t.Fatalf("Run: %v", err)
		}
	case <-time.After(5 * time.Second):
	}
}

func sh(t *testing.T, args ...string) {
	t.Helper()
	if out, err := exec.Command(args[0], args[1:]...).CombinedOutput(); err != nil {
		t.Logf("%v: %v (%s)", args, err, strings.TrimSpace(string(out)))
	}
}

func openTun(name string) (*os.File, error) {
	f, err := os.OpenFile("/dev/net/tun", os.O_RDWR, 0)
	if err != nil {
		return nil, err
	}
	var ifr [40]byte
	copy(ifr[:], name)
	binary.LittleEndian.PutUint16(ifr[16:], syscall.IFF_TUN|syscall.IFF_NO_PI)
	if _, _, errno := syscall.Syscall(syscall.SYS_IOCTL, f.Fd(), uintptr(0x400454ca), uintptr(unsafe.Pointer(&ifr[0]))); errno != 0 {
		f.Close()
		return nil, errno
	}
	return f, nil
}

// fakeTorSink — SOCKS5, как Tor: CONNECT по имени или адресу. Куда бы ни
// просили, отдаёт эхо-ответ 200, чтобы проверить путь данных.
func fakeTorSink(t *testing.T, onDial func(host string, port int)) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				h := make([]byte, 2)
				if _, err := io.ReadFull(c, h); err != nil {
					return
				}
				_, _ = io.CopyN(io.Discard, c, int64(h[1]))
				_, _ = c.Write([]byte{5, 0})
				req := make([]byte, 4)
				if _, err := io.ReadFull(c, req); err != nil {
					return
				}
				host, port, ok := readDestName(c, req[3])
				if !ok {
					return
				}
				if onDial != nil {
					onDial(host, port)
				}
				_, _ = c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0})
				br := bufio.NewReader(c)
				_, _ = br.ReadString('\n')
				_, _ = c.Write([]byte("HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nok"))
			}(c)
		}
	}()
	return ln.Addr().String()
}
