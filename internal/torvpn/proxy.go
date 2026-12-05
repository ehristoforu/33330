package torvpn

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"sync"
	"time"
)

// relay — локальный SOCKS5-сервер для tun2socks.
//
// Tor умеет только TCP через SOCKS и DNS через DNSPort; UDP ASSOCIATE он не
// поддерживает. Поэтому TCP CONNECT пробрасывается в Tor SOCKS, а UDP с
// портом 53 уходит в Tor DNSPort, остальной UDP отбрасывается (как в Orbot).
type relay struct {
	ln       net.Listener
	torSocks string
	torDNS   string
	ctx      context.Context
	wg       sync.WaitGroup
}

func startRelay(ctx context.Context, listen, torSocks, torDNS string) (*relay, error) {
	ln, err := net.Listen("tcp", listen)
	if err != nil {
		return nil, err
	}
	r := &relay{ln: ln, torSocks: torSocks, torDNS: torDNS, ctx: ctx}
	r.wg.Add(1)
	go r.acceptLoop()
	return r, nil
}

func (r *relay) acceptLoop() {
	defer r.wg.Done()
	for {
		c, err := r.ln.Accept()
		if err != nil {
			return
		}
		r.wg.Add(1)
		go func() {
			defer r.wg.Done()
			handleSocks(c, r.torSocks, r.torDNS)
		}()
	}
}

func (r *relay) Close() {
	_ = r.ln.Close()
	r.wg.Wait()
}

func readN(c net.Conn, n int) ([]byte, error) {
	b := make([]byte, n)
	_, err := io.ReadFull(c, b)
	return b, err
}

func handleSocks(c net.Conn, torSocks, torDNS string) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))

	// client greeting
	h, err := readN(c, 2)
	if err != nil || h[0] != 5 {
		return
	}
	if _, err := readN(c, int(h[1])); err != nil {
		return
	}
	if _, err := c.Write([]byte{5, 0}); err != nil {
		return
	}

	// request header: ver cmd rsv atyp
	req, err := readN(c, 4)
	if err != nil || req[0] != 5 {
		return
	}
	addr, err := readAddr(c, req[3])
	if err != nil {
		return
	}
	request := append(append([]byte(nil), req...), addr...)

	switch req[1] {
	case 1: // CONNECT
		copySocksConnect(c, torSocks, torDNS, request)
	case 3: // UDP ASSOCIATE
		_ = c.SetDeadline(time.Time{})
		udpAssociate(c, torDNS)
	default:
		_, _ = c.Write([]byte{5, 7, 0, 1, 0, 0, 0, 0, 0, 0})
	}
}

func readAddr(c net.Conn, atyp byte) ([]byte, error) {
	switch atyp {
	case 1:
		return readN(c, 4+2)
	case 4:
		return readN(c, 16+2)
	case 3:
		l, err := readN(c, 1)
		if err != nil {
			return nil, err
		}
		rest, err := readN(c, int(l[0])+2)
		if err != nil {
			return nil, err
		}
		return append(l, rest...), nil
	}
	return nil, errors.New("socks: bad atyp")
}

func copySocksConnect(c net.Conn, torSocks, torDNS string, request []byte) {
	// DNS-over-TCP к фейковому DNS в туннеле нельзя отдавать в Tor
	// (10.99.0.1 — не интернет-адрес): 53 обслуживаем через DNSPort,
	// 853 (DoT) отклоняем, чтобы Android откатился на 53.
	if len(request) >= 2 {
		switch binary.BigEndian.Uint16(request[len(request)-2:]) {
		case 53:
			dnsOverTCP(c, torDNS)
			return
		case 853:
			_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
	}
	up, err := net.Dial("tcp", torSocks)
	if err != nil {
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer up.Close()
	_ = up.SetDeadline(time.Now().Add(30 * time.Second))
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	// SOCKS5 greeting to Tor
	if _, err := up.Write([]byte{5, 1, 0}); err != nil {
		return
	}
	greet, err := readN(up, 2)
	if err != nil || greet[0] != 5 || greet[1] != 0 {
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	if _, err := up.Write(request); err != nil {
		return
	}
	// reply: ver rep rsv atyp + addr
	rep, err := readN(up, 4)
	if err != nil {
		return
	}
	rest, err := readAddr(up, rep[3])
	if err != nil {
		return
	}
	if _, err := c.Write(append(rep, rest...)); err != nil || rep[1] != 0 {
		return
	}
	_ = c.SetDeadline(time.Time{})
	_ = up.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	go func() { _, _ = io.Copy(up, c); done <- struct{}{} }()
	go func() { _, _ = io.Copy(c, up); done <- struct{}{} }()
	<-done
}

// udpAssociate отвечает на UDP ASSOCIATE и проксирует DNS (порт 53) в Tor DNSPort.
func udpAssociate(control net.Conn, torDNS string) {
	uc, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		_, _ = control.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer uc.Close()
	port := uc.LocalAddr().(*net.UDPAddr).Port
	reply := []byte{5, 0, 0, 1, 127, 0, 0, 1, byte(port >> 8), byte(port)}
	if _, err := control.Write(reply); err != nil {
		return
	}
	go func() {
		// контрольный TCP закрыт — освобождаем UDP
		_, _ = io.Copy(io.Discard, control)
		_ = uc.Close()
	}()

	buf := make([]byte, 65536)
	for {
		n, src, err := uc.ReadFromUDP(buf)
		if err != nil {
			return
		}
		payload, atyp, addrTail, ok := parseUDPHeader(buf[:n])
		if !ok {
			continue
		}
		// Только DNS; остальной UDP Tor не несёт.
		if len(addrTail) < 2 || binary.BigEndian.Uint16(addrTail[len(addrTail)-2:]) != 53 {
			continue
		}
		ans, err := queryDNS(torDNS, payload)
		if err != nil {
			continue
		}
		out := make([]byte, 0, 3+1+len(addrTail)+len(ans))
		out = append(out, 0, 0, 0) // RSV, FRAG
		out = append(out, atyp)
		out = append(out, addrTail...)
		out = append(out, ans...)
		_, _ = uc.WriteToUDP(out, src)
	}
}

// parseUDPHeader разбирает SOCKS5 UDP request: RSV(2) FRAG(1) ATYP ADDR PORT DATA.
func parseUDPHeader(b []byte) (payload []byte, atyp byte, addrTail []byte, ok bool) {
	if len(b) < 4 {
		return nil, 0, nil, false
	}
	if b[2] != 0 { // fragmentation не поддерживаем
		return nil, 0, nil, false
	}
	atyp = b[3]
	off := 4
	switch atyp {
	case 1:
		if len(b) < off+4+2 {
			return nil, 0, nil, false
		}
		off += 4
	case 4:
		if len(b) < off+16+2 {
			return nil, 0, nil, false
		}
		off += 16
	case 3:
		if len(b) < off+1 {
			return nil, 0, nil, false
		}
		l := int(b[off])
		if len(b) < off+1+l+2 {
			return nil, 0, nil, false
		}
		off += 1 + l
	default:
		return nil, 0, nil, false
	}
	off += 2 // port
	return b[off:], atyp, b[4:off], true
}

// dnsOverTCP обслуживает DNS-over-TCP через Tor DNSPort.
func dnsOverTCP(c net.Conn, torDNS string) {
	if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})
	for {
		l := make([]byte, 2)
		if _, err := io.ReadFull(c, l); err != nil {
			return
		}
		n := int(binary.BigEndian.Uint16(l))
		if n == 0 {
			return
		}
		q := make([]byte, n)
		if _, err := io.ReadFull(c, q); err != nil {
			return
		}
		ans, err := queryDNS(torDNS, q)
		if err != nil || len(ans) > 65535 {
			return
		}
		out := make([]byte, 2+len(ans))
		binary.BigEndian.PutUint16(out, uint16(len(ans)))
		copy(out[2:], ans)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

func queryDNS(torDNS string, q []byte) ([]byte, error) {
	c, err := net.Dial("udp", torDNS)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	if _, err := c.Write(q); err != nil {
		return nil, err
	}
	b := make([]byte, 4096)
	n, err := c.Read(b)
	if err != nil {
		return nil, err
	}
	return b[:n], nil
}
