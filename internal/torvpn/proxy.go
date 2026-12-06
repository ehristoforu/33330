package torvpn

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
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
	statMu.Lock()
	socksConn++
	n := socksConn
	statMu.Unlock()
	if n <= 30 || n%25 == 0 {
		stage("socks-conn|%d", n)
	}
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
		udpAssociate(c, torSocks, torDNS)
	default:
		_, _ = c.Write([]byte{5, 7, 0, 1, 0, 0, 0, 0, 0, 0})
	}
}

// socksDest печатает адрес из SOCKS-запроса (ATYP ADDR PORT) для лога.
func socksDest(request []byte) string {
	if len(request) < 5 {
		return "?"
	}
	switch request[3] {
	case 1:
		if len(request) >= 10 {
			return net.IP(request[4:8]).String() + ":" + fmt.Sprint(binary.BigEndian.Uint16(request[8:10]))
		}
	case 4:
		if len(request) >= 22 {
			return "[" + net.IP(request[4:20]).String() + "]:" + fmt.Sprint(binary.BigEndian.Uint16(request[20:22]))
		}
	case 3:
		l := int(request[4])
		if len(request) >= 5+l+2 {
			return string(request[5:5+l]) + ":" + fmt.Sprint(binary.BigEndian.Uint16(request[5+l:5+l+2]))
		}
	}
	return "?"
}

// firstBytes пишет в лог первый байт каждого направления — видно, идут ли
// данные от приложения и обратно.
type firstBytes struct {
	w    io.Writer
	dir  string
	dest string
	once sync.Once
}

func (f *firstBytes) Write(p []byte) (int, error) {
	f.once.Do(func() { stage("tcp-first|%s|dst=%s|len=%d", f.dir, f.dest, len(p)) })
	return f.w.Write(p)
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
			dnsOverTCP(c, torSocks, torDNS)
			return
		case 853:
			_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
	}
	up, err := net.Dial("tcp", torSocks)
	if err != nil {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|dial tor: %v", err) })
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
	if _, err := readAddr(up, rep[3]); err != nil {
		return
	}
	if rep[1] != 0 {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|rep=%d", rep[1]) })
		// Канонический отказ: не пересылаем адрес из ответа Tor, чтобы клиент
		// не спотыкался о необычный ATYP.
		_, _ = c.Write([]byte{5, rep[1], 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	statTCP(true)
	// BND.ADDR для CONNECT не используется — отдаём 0.0.0.0:0.
	if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	tcpOKOnce.Do(func() { stage("tcp-ok") })
	_ = c.SetDeadline(time.Time{})
	_ = up.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	var upBytes, downBytes int64
	dest := socksDest(request)
	go func() { upBytes, _ = io.Copy(&firstBytes{w: up, dir: "up", dest: dest}, c); done <- struct{}{} }()
	go func() { downBytes, _ = io.Copy(&firstBytes{w: c, dir: "down", dest: dest}, up); done <- struct{}{} }()
	// Ждём оба направления: закрытие по первой половине обрывало докачку.
	<-done
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	_ = up.SetDeadline(time.Now().Add(30 * time.Second))
	<-done
	statMu.Lock()
	connN := socksConn
	statMu.Unlock()
	if upBytes+downBytes == 0 || connN <= 30 || connN%25 == 0 {
		stage("tcp-done|dst=%s up=%d down=%d", socksDest(request), upBytes, downBytes)
	}
}

// udpAssociate отвечает на UDP ASSOCIATE и проксирует DNS (порт 53) в Tor DNSPort.
func udpAssociate(control net.Conn, torSocks, torDNS string) {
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
		udpFirstOnce.Do(func() { stage("udp|dns-query len=%d", len(payload)) })
		// UDP-DNS отвечаем полным ответом, запрос уходит DNS-over-TCP
		// через Tor SOCKS: Tor не несёт UDP.
		ans, err := dnsQuery(torDNS, torSocks, payload)
		if err != nil {
			statDNS(false)
			dnsFailOnce.Do(func() { stage("dns-fail|%v", err) })
			continue
		}
		statDNS(true)
		dnsFirstOnce.Do(func() {
			rcode := -1
			if len(ans) >= 4 {
				rcode = int(ans[3] & 0x0f)
			}
			stage("dns-ok|rcode=%d len=%d", rcode, len(ans))
		})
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
func dnsOverTCP(c net.Conn, torSocks, torDNS string) {
	stage("dns-tcp|client")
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
		ans, err := dnsQuery(torDNS, torSocks, q)
		if err != nil || len(ans) > 65535 {
			statDNS(false)
			return
		}
		statDNS(true)
		out := make([]byte, 2+len(ans))
		binary.BigEndian.PutUint16(out, uint16(len(ans)))
		copy(out[2:], ans)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

// truncatedDNS превращает DNS-запрос в усечённый ответ (QR+TC, rcode=0,
// ANCOUNT=QDCOUNT), чтобы клиент повторил запрос по TCP. Так делает Orbot:
// UDP через Tor не ходит, а TCP-DNS уходит в Tor SOCKS.
func truncatedDNS(q []byte) ([]byte, error) {
	const header = 12
	if len(q) < header {
		return nil, errors.New("dns: short query")
	}
	out := append([]byte(nil), q...)
	out[2] |= 0x82 // QR = response, TC = truncated
	out[3] &= 0xF0 // RCODE = 0 (NOERROR)
	qd := binary.BigEndian.Uint16(out[4:6])
	binary.BigEndian.PutUint16(out[6:8], qd)
	return out, nil
}

// dnsQuery: сначала DNS-over-TCP к 9.9.9.9 через Tor SOCKS, затем DNSPort.
// DNSPort Tor отвечает NOTIMP на EDNS-запросы Android (rcode=4), поэтому он
// только как запасной путь.
func dnsQuery(torDNS, torSocks string, q []byte) ([]byte, error) {
	ans, err := queryDNSOverSocks(torSocks, q)
	if err == nil && len(ans) >= 4 && ans[3]&0x0f != 4 {
		return ans, nil
	}
	ans2, err2 := queryDNS(torDNS, q)
	if err2 == nil {
		return ans2, nil
	}
	if err != nil {
		return nil, fmt.Errorf("socks-tcp: %v; dnsport: %v", err, err2)
	}
	return nil, err2
}

// queryDNSOverSocks шлёт DNS-over-TCP к 9.9.9.9:53 через Tor SOCKS.
func queryDNSOverSocks(torSocks string, q []byte) ([]byte, error) {
	up, err := net.Dial("tcp", torSocks)
	if err != nil {
		return nil, err
	}
	defer up.Close()
	_ = up.SetDeadline(time.Now().Add(15 * time.Second))
	if _, err := up.Write([]byte{5, 1, 0}); err != nil {
		return nil, err
	}
	g, err := readN(up, 2)
	if err != nil || g[0] != 5 || g[1] != 0 {
		return nil, errors.New("socks: greeting")
	}
	req := []byte{5, 1, 0, 1, 9, 9, 9, 9, 0, 53}
	if _, err := up.Write(req); err != nil {
		return nil, err
	}
	rep, err := readN(up, 4)
	if err != nil {
		return nil, err
	}
	if _, err := readAddr(up, rep[3]); err != nil {
		return nil, err
	}
	if rep[1] != 0 {
		return nil, fmt.Errorf("socks: connect rep=%d", rep[1])
	}
	msg := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(msg, uint16(len(q)))
	copy(msg[2:], q)
	if _, err := up.Write(msg); err != nil {
		return nil, err
	}
	l, err := readN(up, 2)
	if err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(l))
	if n == 0 || n > 65535 {
		return nil, errors.New("dns: bad size")
	}
	ans := make([]byte, n)
	if _, err := io.ReadFull(up, ans); err != nil {
		return nil, err
	}
	return ans, nil
}

var (
	dnsFailOnce  sync.Once
	dnsFirstOnce sync.Once
	udpFirstOnce sync.Once
	tcpFailOnce  sync.Once
	tcpOKOnce    sync.Once
	socksConn    int
)

// Счётчики релея: раз в 10 событий печатают сводку в лог приложения.
var (
	statMu                    sync.Mutex
	tcpTries, tcpOks, tcpErrs int
	dnsTries, dnsOks, dnsErrs int
)

func statTCP(ok bool) {
	statMu.Lock()
	defer statMu.Unlock()
	tcpTries++
	if ok {
		tcpOks++
	} else {
		tcpErrs++
	}
	if tcpTries%10 == 0 || tcpTries == 1 {
		stage("tcp|tries=%d ok=%d fail=%d", tcpTries, tcpOks, tcpErrs)
	}
}

func statDNS(ok bool) {
	statMu.Lock()
	defer statMu.Unlock()
	dnsTries++
	if ok {
		dnsOks++
	} else {
		dnsErrs++
	}
	if dnsTries%10 == 0 || dnsTries == 1 {
		stage("dns|tries=%d ok=%d fail=%d", dnsTries, dnsOks, dnsErrs)
	}
}

// stage печатает машинную строку в лог приложения (редко: только факты отказов).
func stage(format string, args ...any) {
	fmt.Printf("STAGE|tor|"+format+"\n", args...)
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
