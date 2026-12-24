package baseengine

import (
	"io"
	"net"
	"testing"
	"time"
)

type dpiSimMode string

const (
	simHTTP403   dpiSimMode = "http403"
	simTLSAlert  dpiSimMode = "tlsalert"
	simNormal    dpiSimMode = "normal"
	simBlackhole dpiSimMode = "blackhole"
	simRST       dpiSimMode = "rst"
	simShaped    dpiSimMode = "shaped"
)

type dpiSimServer struct {
	ln   net.Listener
	addr string
	done chan struct{}
}

func startDPISim(t *testing.T, mode dpiSimMode, payload []byte) *dpiSimServer {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	s := &dpiSimServer{ln: ln, addr: ln.Addr().String(), done: make(chan struct{})}
	go func() {
		defer close(s.done)
		for {
			conn, err := ln.Accept()
			if err != nil {
				return
			}
			go handleDPISim(conn, mode, payload)
		}
	}()
	t.Cleanup(func() {
		_ = ln.Close()
		select {
		case <-s.done:
		case <-time.After(time.Second):
		}
	})
	return s
}

func handleDPISim(conn net.Conn, mode dpiSimMode, payload []byte) {
	defer conn.Close()
	if tc, ok := conn.(*net.TCPConn); ok {
		_, _ = io.CopyN(io.Discard, tc, int64(len(payload)))
	}
	switch mode {
	case simHTTP403:
		_, _ = conn.Write([]byte("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n"))
	case simTLSAlert:
		_, _ = conn.Write([]byte{0x15, 0x03, 0x03, 0x00, 0x02, 0x02, 0x28})
	case simNormal:
		_, _ = conn.Write([]byte{0x16, 0x03, 0x03, 0x00, 0x04, 0x02, 0x00, 0x00, 0x00})
	case simShaped:
		buf := make([]byte, 16384)
		for i := range buf {
			buf[i] = 0x17
		}
		chunk := 1024
		for off := 0; off < len(buf); off += chunk {
			if _, err := conn.Write(buf[off : off+chunk]); err != nil {
				return
			}
			time.Sleep(5 * time.Millisecond)
		}
	case simBlackhole:
		time.Sleep(1600 * time.Millisecond)
	case simRST:
		if tc, ok := conn.(*net.TCPConn); ok {
			_ = tc.SetLinger(0)
		}
	}
}

func dialDPISim(t *testing.T, s *dpiSimServer) *net.TCPConn {
	t.Helper()
	c, err := net.DialTimeout("tcp", s.addr, time.Second)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	t.Cleanup(func() { _ = c.Close() })
	return c.(*net.TCPConn)
}

func TestDPISimulatorClassification(t *testing.T) {
	hello := buildMinimalHelloWithSupportedVersions([]uint16{0x0304})
	e := &Engine{cfg: &Config{TLSTimeoutMS: 1200}}
	cases := []struct {
		mode   dpiSimMode
		detect int
		errOK  bool
	}{
		{simHTTP403, DetectHTTP, false},
		{simTLSAlert, DetectTLS, false},
		{simNormal, 0, false},
		{simShaped, DetectTLS, false},
		{simBlackhole, DetectTO, true},
		{simRST, DetectConn, true},
	}
	for _, tc := range cases {
		t.Run(string(tc.mode), func(t *testing.T) {
			srv := startDPISim(t, tc.mode, hello)
			conn := dialDPISim(t, srv)
			if _, err := conn.Write(hello); err != nil {
				t.Fatalf("write: %v", err)
			}
			prefix, detect, err := e.readServerPrefix(conn, hello, nil)
			if detect != tc.detect {
				t.Fatalf("detect = %d (%s), want %d (%s), prefix=%d err=%v", detect, detectLabel(detect), tc.detect, detectLabel(tc.detect), len(prefix), err)
			}
			if tc.errOK && err == nil {
				t.Fatal("expected error")
			}
			if tc.detect == DetectHTTP || tc.detect == DetectTLS {
				if len(prefix) == 0 {
					t.Fatal("expected prefix bytes")
				}
			}
		})
	}
}

func TestDPISimulatorReadCap(t *testing.T) {
	hello := buildMinimalHelloWithSupportedVersions([]uint16{0x0304})
	srv := startDPISim(t, simNormal, hello)
	conn := dialDPISim(t, srv)
	if _, err := conn.Write(hello); err != nil {
		t.Fatalf("write: %v", err)
	}
	e := &Engine{cfg: &Config{TLSTimeoutMS: 1200, TCPToBytesLim: 1024}}
	prefix, detect, err := e.readServerPrefix(conn, hello, nil)
	if err != nil || detect != 0 || len(prefix) != 9 {
		t.Fatalf("prefix=%d detect=%d err=%v", len(prefix), detect, err)
	}
}

func TestParseHTTPStatusCodeSimulator(t *testing.T) {
	cases := []struct {
		raw  string
		code int
	}{
		{"HTTP/1.1 403 Forbidden\r\n\r\n", 403},
		{"HTTP/1.1 302 Found\r\n\r\n", 302},
		{"HTTP/1.0 451 Unavailable\r\n\r\n", 451},
		{"HTTP/1.1 200 OK\r\n\r\n", 200},
		{"SSH-2.0", 0},
	}
	for _, tc := range cases {
		if got := parseHTTPStatusCode([]byte(tc.raw)); got != tc.code {
			t.Fatalf("%q => %d, want %d", tc.raw, got, tc.code)
		}
	}
}
