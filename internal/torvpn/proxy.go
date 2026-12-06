package torvpn

import (
	"bufio"
	"bytes"
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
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

// closeWrite полузакрывает TCP-соединение (не трогая чтение).
func closeWrite(c net.Conn) {
	if cw, ok := c.(interface{ CloseWrite() error }); ok {
		_ = cw.CloseWrite()
	}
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
	if n <= 30 || n%25 == 0 {
		stage("socks|conn=%d|cmd=%d|dst=%s", n, req[1], socksDest(request))
	}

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
			// Отказ «в соединении» — Android быстро откатывается на обычный DNS.
			_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
	}
	up, err := net.Dial("tcp", torSocks)
	if err != nil {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|dial tor: %v", err) })
		stageTCP("dial-tor", request, err)
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer up.Close()
	_ = up.SetDeadline(time.Now().Add(30 * time.Second))
	_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	// SOCKS5 greeting to Tor
	if _, err := up.Write([]byte{5, 1, 0}); err != nil {
		stageTCP("tor-greeting-write", request, err)
		return
	}
	greet, err := readN(up, 2)
	if err != nil || greet[0] != 5 || greet[1] != 0 {
		stageTCP("tor-greeting", request, fmt.Errorf("%v %v", greet, err))
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	if _, err := up.Write(request); err != nil {
		stageTCP("tor-request-write", request, err)
		return
	}
	// reply: ver rep rsv atyp + addr
	rep, err := readN(up, 4)
	if err != nil {
		stageTCP("tor-reply", request, err)
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	if _, err := readAddr(up, rep[3]); err != nil {
		stageTCP("tor-reply-addr", request, err)
		_, _ = c.Write([]byte{5, 1, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	if rep[1] != 0 {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|rep=%d", rep[1]) })
		stageTCP(fmt.Sprintf("tor-rep=%d", rep[1]), request, nil)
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
	done := make(chan string, 2)
	var upBytes, downBytes int64
	dest := socksDest(request)
	go func() {
		upBytes, _ = io.Copy(&firstBytes{w: up, dir: "up", dest: dest}, c)
		done <- "up"
	}()
	go func() {
		downBytes, _ = io.Copy(&firstBytes{w: c, dir: "down", dest: dest}, up)
		done <- "down"
	}()
	// Ждём оба направления: закрытие по первой половине обрывало докачку.
	// Закрытую сторону тут же полузакрываем, чтобы вторая увидела EOF, а не
	// ждала полный таймаут.
	first := <-done
	if first == "up" {
		closeWrite(up)
	} else {
		closeWrite(c)
	}
	_ = c.SetDeadline(time.Now().Add(15 * time.Second))
	_ = up.SetDeadline(time.Now().Add(15 * time.Second))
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
			udpDropOnce.Do(func() { stage("udp|drop|dst=?|len=%d", len(payload)) })
			continue
		}
		udpFirstOnce.Do(func() { stage("udp|dns-query len=%d", len(payload)) })
		// UDP-DNS отвечаем полным ответом, запрос уходит DNS-over-TCP
		// через Tor SOCKS: Tor не несёт UDP.
		ans, err := dnsQuery(torSocks, torDNS, payload)
		if err != nil {
			statDNS(false)
			stageDNS("fail", payload, 0, 0, err)
			// Не оставляем клиента без ответа: SERVFAIL быстрее, чем таймаут.
			ans = servfail(payload)
		} else {
			statDNS(true)
			stageDNS("ok", payload, answerRCode(ans), len(ans), nil)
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

// dnsOverTCP обслуживает DNS-over-TCP: Android уходит в TCP, если увидел TC
// в UDP-ответе, и ещё пробует DoT (853) — его мы отклоняем, чтобы он откатился.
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
		ans, err := dnsQuery(torSocks, torDNS, q)
		if err != nil || len(ans) > 65535 {
			statDNS(false)
			stageDNS("fail-tcp", q, 0, 0, err)
			ans = servfail(q)
		} else {
			statDNS(true)
			stageDNS("ok-tcp", q, answerRCode(ans), len(ans), nil)
		}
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

// dnsQuery спрашивает у Tor по цепочке: DNS-over-TCP к 9.9.9.9:53 через SOCKS,
// затем DoH к Cloudflare (443 у выходов Tor разрешён почти всегда), затем
// DNSPort. Ответ с RCODE NOTIMP (так DNSPort отвечает на EDNS от Android) не
// считается успехом — приложению он бесполезен.
func dnsQuery(torSocks, torDNS string, q []byte) ([]byte, error) {
	// DDR (RFC 9462): Android спрашивает _dns.resolver.arpa, какие шифрованные
	// резолверы есть у сети. Мы DoT не умеем — отвечаем NXDOMAIN, иначе
	// Android идёт на 10.0.0.1:853, получает отказ и считает DNS сети сломанным.
	if strings.EqualFold(dnsQName(q), "_dns.resolver.arpa") {
		return nxdomain(q), nil
	}
	deadline := time.Now().Add(8 * time.Second)
	var errs []string

	if ans, err := dnsTCP(torSocks, "9.9.9.9", 53, q, deadline); err == nil && answerUsable(q, ans) {
		return ans, nil
	} else if err != nil {
		errs = append(errs, "tcp53: "+err.Error())
	} else {
		errs = append(errs, fmt.Sprintf("tcp53: rcode=%d", answerRCode(ans)))
	}

	if ans, err := dnsDoH(torSocks, q, deadline); err == nil && answerUsable(q, ans) {
		return ans, nil
	} else if err != nil {
		errs = append(errs, "doh: "+err.Error())
	} else {
		errs = append(errs, fmt.Sprintf("doh: rcode=%d", answerRCode(ans)))
	}

	if ans, err := queryDNS(torDNS, q, deadline); err == nil && answerUsable(q, ans) {
		return ans, nil
	} else if err != nil {
		errs = append(errs, "dnsport: "+err.Error())
	} else {
		errs = append(errs, fmt.Sprintf("dnsport: rcode=%d", answerRCode(ans)))
	}
	return nil, errors.New(strings.Join(errs, "; "))
}

// dnsTCP — один DNS-запрос по TCP (RFC 1035, 2-байтовая длина) через Tor SOCKS.
func dnsTCP(torSocks, host string, port int, q []byte, deadline time.Time) ([]byte, error) {
	up, err := dialSocks(torSocks, host, port, deadline)
	if err != nil {
		return nil, err
	}
	defer up.Close()
	_ = up.SetDeadline(deadline)
	msg := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(msg, uint16(len(q)))
	copy(msg[2:], q)
	if _, err := up.Write(msg); err != nil {
		return nil, err
	}
	l := make([]byte, 2)
	if _, err := io.ReadFull(up, l); err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(l))
	if n == 0 {
		return nil, errors.New("dns: bad size")
	}
	ans := make([]byte, n)
	if _, err := io.ReadFull(up, ans); err != nil {
		return nil, err
	}
	return ans, nil
}

// dnsDoH — DNS-over-HTTPS (RFC 8484) через Tor SOCKS. Порт 443 выходы Tor
// пускают всегда, поэтому это надёжный запасной путь после TCP:53.
func dnsDoH(torSocks string, q []byte, deadline time.Time) ([]byte, error) {
	const server = "cloudflare-dns.com"
	raw, err := dialSocks(torSocks, server, 443, deadline)
	if err != nil {
		return nil, err
	}
	defer raw.Close()
	tc := tls.Client(raw, &tls.Config{ServerName: server, MinVersion: tls.VersionTLS12})
	_ = tc.SetDeadline(deadline)
	if err := tc.Handshake(); err != nil {
		return nil, err
	}
	head := "POST /dns-query HTTP/1.1\r\n" +
		"Host: " + server + "\r\n" +
		"User-Agent: unitt\r\n" +
		"Accept: application/dns-message\r\n" +
		"Content-Type: application/dns-message\r\n" +
		"Content-Length: " + strconv.Itoa(len(q)) + "\r\n" +
		"Connection: close\r\n\r\n"
	if _, err := tc.Write([]byte(head)); err != nil {
		return nil, err
	}
	if _, err := tc.Write(q); err != nil {
		return nil, err
	}
	br := bufio.NewReader(tc)
	status, err := br.ReadString('\n')
	if err != nil {
		return nil, err
	}
	if !strings.Contains(status, " 200 ") {
		return nil, fmt.Errorf("HTTP %s", strings.TrimSpace(status))
	}
	length := -1
	for {
		line, err := br.ReadString('\n')
		if err != nil {
			return nil, err
		}
		line = strings.TrimRight(line, "\r\n")
		if line == "" {
			break
		}
		if v, ok := strings.CutPrefix(strings.ToLower(line), "content-length:"); ok {
			if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil {
				length = n
			}
		}
	}
	if length < 0 || length > 65535 {
		return nil, errors.New("doh: нет Content-Length")
	}
	ans := make([]byte, length)
	if _, err := io.ReadFull(br, ans); err != nil {
		return nil, err
	}
	return ans, nil
}

// dialSocks открывает TCP-соединение через Tor SOCKS. Имя хоста (а не IP)
// отправляем как ATYP=DOMAIN, чтобы резолвил выходной узел.
func dialSocks(torSocks, host string, port int, deadline time.Time) (net.Conn, error) {
	tcpAddr, err := net.ResolveTCPAddr("tcp", torSocks)
	if err != nil {
		return nil, err
	}
	c, err := net.DialTimeout("tcp", tcpAddr.String(), time.Until(deadline))
	if err != nil {
		return nil, err
	}
	_ = c.SetDeadline(deadline)
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		c.Close()
		return nil, err
	}
	g := make([]byte, 2)
	if _, err := io.ReadFull(c, g); err != nil || g[0] != 5 || g[1] != 0 {
		c.Close()
		if err == nil {
			err = errors.New("socks: greeting")
		}
		return nil, err
	}
	var req []byte
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			req = append([]byte{5, 1, 0, 1}, v4...)
		} else {
			req = append([]byte{5, 1, 0, 4}, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			c.Close()
			return nil, errors.New("socks: слишком длинное имя")
		}
		req = append([]byte{5, 1, 0, 3, byte(len(host))}, host...)
	}
	req = append(req, byte(port>>8), byte(port))
	if _, err := c.Write(req); err != nil {
		c.Close()
		return nil, err
	}
	rep, err := readN(c, 4)
	if err != nil {
		c.Close()
		return nil, err
	}
	if _, err := readAddr(c, rep[3]); err != nil {
		c.Close()
		return nil, err
	}
	if rep[1] != 0 {
		c.Close()
		return nil, fmt.Errorf("socks: connect rep=%d", rep[1])
	}
	return c, nil
}

// answerRCode — RCODE из DNS-ответа (-1, если это не ответ).
func answerRCode(ans []byte) int {
	if len(ans) < 4 || ans[2]&0x80 == 0 {
		return -1
	}
	return int(ans[3] & 0x0f)
}

// answerUsable: ответ на этот же запрос (ID/QR) и с осмысленным RCODE.
// NOTIMP (4) от DNSPort приложению не годится — считаем отказом.
func answerUsable(q, ans []byte) bool {
	if len(q) < 12 || len(ans) < 12 {
		return false
	}
	if !bytes.Equal(q[:2], ans[:2]) || ans[2]&0x80 == 0 {
		return false
	}
	switch ans[3] & 0x0f {
	case 0, 3: // NOERROR, NXDOMAIN
		return true
	}
	return false
}

// servfail отвечает на запрос SERVFAIL, сохраняя ID и секцию вопроса: клиент
// сразу видит отказ вместо пятисекундного ожидания.
func servfail(q []byte) []byte {
	out := make([]byte, 12)
	copy(out, []byte{0, 0, 0x81, 0x82, 0, 1, 0, 0, 0, 0, 0, 0})
	if len(q) >= 2 {
		out[0], out[1] = q[0], q[1]
	}
	if len(q) > 12 {
		qd := binary.BigEndian.Uint16(q[4:6])
		end := questionEnd(q)
		if qd > 0 && end > 12 && end <= len(q) {
			out = append(out, q[12:end]...)
			return out
		}
	}
	binary.BigEndian.PutUint16(out[4:6], 0)
	return out
}

// nxdomain отвечает NXDOMAIN, сохраняя ID и секцию вопроса.
func nxdomain(q []byte) []byte {
	out := servfail(q)
	out[3] = out[3]&0xf0 | 3
	return out
}

// questionEnd возвращает смещение конца секции вопроса (QNAME + QTYPE + QCLASS).
func questionEnd(q []byte) int {
	i := 12
	for i < len(q) {
		l := int(q[i])
		if l == 0 {
			i++
			if i+4 <= len(q) {
				return i + 4
			}
			return len(q)
		}
		if l&0xc0 != 0 { // сжатие в вопросе не встречается
			return 0
		}
		i += 1 + l
	}
	return 0
}

// dnsQName печатает имя из вопроса — по логу видно, что именно спрашивает
// приложение.
func dnsQName(q []byte) string {
	if len(q) < 13 {
		return "?"
	}
	var b strings.Builder
	i := 12
	for i < len(q) {
		l := int(q[i])
		if l == 0 {
			break
		}
		if l&0xc0 != 0 || i+1+l > len(q) {
			return "?"
		}
		if b.Len() > 0 {
			b.WriteByte('.')
		}
		b.Write(q[i+1 : i+1+l])
		i += 1 + l
	}
	if b.Len() == 0 {
		return "."
	}
	return truncateText(b.String(), 80)
}

func truncateText(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}

// stageTCP печатает причину отказа для TCP-соединения приложения.
func stageTCP(kind string, request []byte, err error) {
	if err != nil {
		stage("tcp|%s|dst=%s|%v", kind, socksDest(request), err)
		return
	}
	stage("tcp|%s|dst=%s", kind, socksDest(request))
}

var (
	dnsFailOnce  sync.Once
	dnsFirstOnce sync.Once
	udpFirstOnce sync.Once
	udpDropOnce  sync.Once
	tcpFailOnce  sync.Once
	tcpOKOnce    sync.Once
	socksConn    int

	dnsLogMu    sync.Mutex
	dnsLogCount int
)

// stageDNS печатает строку на каждый DNS-запрос (первые 20 и потом каждый
// десятый): видно, что именно спрашивает приложение и что ему ответили.
func stageDNS(kind string, q []byte, rcode, size int, err error) {
	dnsLogMu.Lock()
	dnsLogCount++
	n := dnsLogCount
	dnsLogMu.Unlock()
	if n > 20 && n%10 != 0 {
		return
	}
	if err != nil {
		stage("dns|%s|q=%s|%v", kind, dnsQName(q), err)
		return
	}
	stage("dns|%s|q=%s|rcode=%d|len=%d", kind, dnsQName(q), rcode, size)
}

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

func queryDNS(torDNS string, q []byte, deadline time.Time) ([]byte, error) {
	c, err := net.DialTimeout("udp", torDNS, time.Until(deadline))
	if err != nil {
		return nil, err
	}
	defer c.Close()
	_ = c.SetDeadline(deadline)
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
