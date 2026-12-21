package baseengine

import (
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"
)

type socksServer struct {
	e  *Engine
	ln net.Listener
	wg sync.WaitGroup
}

func startSOCKS(e *Engine) (*socksServer, error) {
	ip := e.cfg.ListenIP
	if ip == "" {
		ip = "0.0.0.0"
	}
	addr := net.JoinHostPort(ip, strconv.Itoa(e.cfg.ListenPort))
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return nil, err
	}
	s := &socksServer{e: e, ln: ln}
	s.wg.Add(1)
	go s.acceptLoop()
	e.logf("SOCKS %s · групп %d · TLS-таймаут %d мс", addr, len(e.cfg.Groups), e.cfg.TLSTimeoutMS)
	return s, nil
}

func (s *socksServer) acceptLoop() {
	defer s.wg.Done()
	for {
		conn, err := s.ln.Accept()
		if err != nil {
			select {
			case <-s.e.ctx.Done():
				return
			default:
			}
			if ne, ok := err.(net.Error); ok && ne.Temporary() {
				time.Sleep(20 * time.Millisecond)
				continue
			}
			return
		}
		s.wg.Add(1)
		go func(c net.Conn) {
			defer s.wg.Done()
			s.handle(c)
		}(conn)
	}
}

func (s *socksServer) close() {
	_ = s.ln.Close()
}

func (s *socksServer) handle(conn net.Conn) {
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(12 * time.Second))
	head := make([]byte, 2)
	if _, err := io.ReadFull(conn, head); err != nil || head[0] != 5 {
		return
	}
	methods := make([]byte, int(head[1]))
	if _, err := io.ReadFull(conn, methods); err != nil {
		return
	}
	if _, err := conn.Write([]byte{5, 0}); err != nil {
		return
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(conn, req); err != nil || req[0] != 5 {
		return
	}
	cmd := req[1]
	atyp := req[3]
	var host string
	var ip netip.Addr
	switch atyp {
	case 1:
		raw := make([]byte, 4)
		if _, err := io.ReadFull(conn, raw); err != nil {
			return
		}
		ip, _ = netip.AddrFromSlice(raw)
		ip = ip.Unmap()
		host = ip.String()
	case 3:
		ln := make([]byte, 1)
		if _, err := io.ReadFull(conn, ln); err != nil {
			return
		}
		name := make([]byte, int(ln[0]))
		if _, err := io.ReadFull(conn, name); err != nil {
			return
		}
		host = string(name)
		if parsed, perr := netip.ParseAddr(host); perr == nil {
			ip = parsed.Unmap()
		}
	case 4:
		raw := make([]byte, 16)
		if _, err := io.ReadFull(conn, raw); err != nil {
			return
		}
		ip, _ = netip.AddrFromSlice(raw)
		host = ip.String()
	default:
		writeSocksReply(conn, 0x08)
		return
	}
	portRaw := make([]byte, 2)
	if _, err := io.ReadFull(conn, portRaw); err != nil {
		return
	}
	port := int(binary.BigEndian.Uint16(portRaw))
	if port <= 0 {
		writeSocksReply(conn, 0x01)
		return
	}
	switch cmd {
	case 1:
		if !s.e.cfg.Resolve && ip.IsValid() == false {
			writeSocksReply(conn, 0x02)
			return
		}
		if err := writeSocksReply(conn, 0); err != nil {
			return
		}
		_ = conn.SetDeadline(time.Time{})
		target := targetAddr{Host: host, IP: ip, Port: port}
		s.e.proxyConn(conn, target)
	case 3:
		if !s.e.cfg.UDP {
			writeSocksReply(conn, 0x07)
			return
		}
		if err := s.e.serveSocksUDP(conn); err != nil {
			_ = err
		}
	default:
		writeSocksReply(conn, 0x07)
	}
}

func writeSocksReply(conn net.Conn, code byte) error {
	reply := []byte{5, code, 0, 1, 0, 0, 0, 0, 0, 0}
	_, err := conn.Write(reply)
	return err
}

func (e *Engine) serveSocksUDP(conn net.Conn) error {
	bindIP := net.IPv4(127, 0, 0, 1)
	if parsed := net.ParseIP(e.cfg.ListenIP); parsed != nil && !parsed.IsUnspecified() {
		bindIP = parsed
		if v4 := parsed.To4(); v4 != nil {
			bindIP = v4
		} else {
			bindIP = net.IPv4(127, 0, 0, 1)
		}
	}
	clientConn, err := net.ListenUDP("udp", &net.UDPAddr{IP: bindIP, Port: 0})
	if err != nil {
		_ = writeSocksReply(conn, 0x01)
		return err
	}
	defer clientConn.Close()
	local := clientConn.LocalAddr().(*net.UDPAddr)
	reply := make([]byte, 10)
	reply[0] = 5
	reply[1] = 0
	reply[2] = 0
	reply[3] = 1
	copy(reply[4:8], local.IP.To4())
	binary.BigEndian.PutUint16(reply[8:10], uint16(local.Port))
	if _, err := conn.Write(reply); err != nil {
		return err
	}
	_ = conn.SetDeadline(time.Time{})
	done := make(chan struct{})
	go func() {
		buf := make([]byte, 1)
		_, _ = conn.Read(buf)
		close(done)
		_ = clientConn.Close()
	}()
	buf := make([]byte, 65535)
	for {
		n, from, err := clientConn.ReadFromUDP(buf)
		if err != nil {
			select {
			case <-done:
				return nil
			default:
			}
			return err
		}
		if n < 10 {
			continue
		}
		host, port, payload, ok := parseSocksUDPHeader(buf[:n])
		if !ok {
			continue
		}
		resp, rerr := e.udpRoundTrip(host, port, payload)
		if rerr != nil {
			continue
		}
		packet := buildSocksUDPResponse(host, port, resp)
		_, _ = clientConn.WriteToUDP(packet, from)
	}
}

func parseSocksUDPHeader(buf []byte) (string, int, []byte, bool) {
	if len(buf) < 10 || buf[0] != 0 || buf[1] != 0 || buf[2] != 0 {
		return "", 0, nil, false
	}
	atyp := buf[3]
	off := 4
	var host string
	switch atyp {
	case 1:
		if len(buf) < 10 {
			return "", 0, nil, false
		}
		host = net.IP(buf[4:8]).String()
		off = 8
	case 3:
		if len(buf) < 5 {
			return "", 0, nil, false
		}
		ln := int(buf[4])
		if len(buf) < 5+ln+2 {
			return "", 0, nil, false
		}
		host = string(buf[5 : 5+ln])
		off = 5 + ln
	case 4:
		if len(buf) < 22 {
			return "", 0, nil, false
		}
		host = net.IP(buf[4:20]).String()
		off = 20
	default:
		return "", 0, nil, false
	}
	if off+2 > len(buf) {
		return "", 0, nil, false
	}
	port := int(binary.BigEndian.Uint16(buf[off : off+2]))
	return host, port, buf[off+2:], true
}

func buildSocksUDPResponse(host string, port int, payload []byte) []byte {
	var header []byte
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			header = append(header, 0, 0, 0, 1)
			header = append(header, v4...)
		} else {
			header = append(header, 0, 0, 0, 4)
			header = append(header, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			host = host[:255]
		}
		header = append(header, 0, 0, 0, 3, byte(len(host)))
		header = append(header, host...)
	}
	p := make([]byte, 2)
	binary.BigEndian.PutUint16(p, uint16(port))
	header = append(header, p...)
	return append(header, payload...)
}
