package torvpn

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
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
			// Выходим только когда листенер закрыли. Раньше любая ошибка
			// (например, EMFILE при куче висящих соединений) убивала цикл
			// навсегда: релей замолкал, и tun2socks не мог даже подключиться
			// к 127.0.0.1 — в логе 'dial ... i/o timeout'.
			if errors.Is(err, net.ErrClosed) {
				return
			}
			acceptFailOnce.Do(func() { stage("accept-fail|%v", err) })
			time.Sleep(50 * time.Millisecond)
			continue
		}
		r.wg.Add(1)
		go func() {
			defer r.wg.Done()
			defer func() {
				if p := recover(); p != nil {
					stage("panic|%v", p)
				}
			}()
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
	// (10.0.0.1 — не интернет-адрес): отвечаем сами, 853 (DoT) отклоняем,
	// чтобы Android откатился на 53.
	if len(request) >= 2 {
		switch binary.BigEndian.Uint16(request[len(request)-2:]) {
		case 53:
			dnsOverTCP(c)
			return
		case 853:
			// Отказ «в соединении» — Android быстро откатывается на обычный DNS.
			_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
	}
	// Фейковый адрес из пула mapdns -> отдаём Tor имя, а не адрес: резолвит
	// выходной узел. Неизвестный адрес из пула — отказ по адресу.
	if name, inFake, known := fakeDest(request); inFake {
		if !known {
			statTCP(false)
			stageTCP("fake-unknown", request, nil)
			_, _ = c.Write([]byte{5, 4, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
		request = rewriteToName(request, name)
	}
	// Локальные и служебные адреса в интернет не ведут: если приложение
	// пришло на такой адрес, значит имя ему подменил оператор/кэш или оно
	// захардкожено. Tor тут бессилен — отвечаем сразу и пишем в лог.
	if isBogonDest(request) {
		statTCP(false)
		stageTCP("bogon", request, nil)
		_, _ = c.Write([]byte{5, 4, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	// tun2socks ждёт ответа на CONNECT не дольше 5 с (tcpConnectTimeout), а Tor
	// со Snowflake собирает схему 5–15 с. Поэтому отвечаем «успех» сразу, а Tor
	// дожидаемся уже после: клиент начнёт слать данные, они подождут в буфере
	// сокета. Если Tor затем откажет — просто закрываем соединение.
	if _, err := c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})

	// Ограничитель одновременных соединений к Tor: каждое держит по два fd
	// (клиент + Tor), а браузер открывает пачками. Без него процесс упирается
	// в лимит дескрипторов и Accept() начинает падать с EMFILE.
	select {
	case upstreamSem <- struct{}{}:
		defer func() { <-upstreamSem }()
	case <-time.After(20 * time.Second):
		stageTCP("busy", request, nil)
		return
	}

	up, err := net.Dial("tcp", torSocks)
	if err != nil {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|dial tor: %v", err) })
		stageTCP("dial-tor", request, err)
		return
	}
	defer up.Close()
	_ = up.SetDeadline(time.Now().Add(45 * time.Second))
	// SOCKS5 greeting to Tor
	if _, err := up.Write([]byte{5, 1, 0}); err != nil {
		stageTCP("tor-greeting-write", request, err)
		return
	}
	greet, err := readN(up, 2)
	if err != nil || greet[0] != 5 || greet[1] != 0 {
		stageTCP("tor-greeting", request, fmt.Errorf("%v %v", greet, err))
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
		return
	}
	if _, err := readAddr(up, rep[3]); err != nil {
		stageTCP("tor-reply-addr", request, err)
		return
	}
	if rep[1] != 0 {
		statTCP(false)
		tcpFailOnce.Do(func() { stage("tcp-fail|rep=%d", rep[1]) })
		stageTCP(fmt.Sprintf("tor-rep=%d", rep[1]), request, nil)
		return
	}
	statTCP(true)
	tcpOKOnce.Do(func() { stage("tcp-ok") })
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
		// Схема Orbot/hev-socks5-tunnel (mapdns): отвечаем фейковым адресом из
		// 198.18.0.0/15, а имя резолвит выходной узел Tor при CONNECT. Никаких
		// запросов к DNS через Tor — они и были источником отказов.
		ans := fakeAnswer(payload)
		statDNS(true)
		stageDNS("ok", payload, answerRCode(ans), len(ans), nil)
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
// в UDP-ответе. Отвечаем так же, как по UDP — фейковым адресом.
func dnsOverTCP(c net.Conn) {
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
		ans := fakeAnswer(q)
		statDNS(true)
		stageDNS("ok-tcp", q, answerRCode(ans), len(ans), nil)
		out := make([]byte, 2+len(ans))
		binary.BigEndian.PutUint16(out, uint16(len(ans)))
		copy(out[2:], ans)
		if _, err := c.Write(out); err != nil {
			return
		}
	}
}

// fakeDNS — пул адресов 198.18.0.0/15 под имена, как mapdns в hev-socks5-tunnel
// (его использует Orbot). Имя резолвит выходной узел Tor при CONNECT, поэтому
// DNS не зависит от того, готов ли Tor прямо сейчас, и не умирает от
// SERVFAIL/NOTIMP.
//
// Диапазон 198.18.0.0/15 (RFC 2544) выбран вместо 240.0.0.0/4: его используют
// clash/sing-box для fake-IP, и браузеры принимают такие адреса. 240/4 часть
// приложений считает «зарезервированным» и отбрасывает ответ.
const fakeDNSBase = 0xC6120000 // 198.18.0.0

type fakeDNS struct {
	mu     sync.Mutex
	byName map[string]net.IP
	byIP   map[string]string
	next   uint32
}

// upstreamSem ограничивает число одновременных соединений к Tor.
var upstreamSem = make(chan struct{}, 64)

var dnsMap = &fakeDNS{byName: map[string]net.IP{}, byIP: map[string]string{}, next: 1}

func (f *fakeDNS) alloc(name string) net.IP {
	f.mu.Lock()
	defer f.mu.Unlock()
	if ip, ok := f.byName[name]; ok {
		return ip
	}
	if len(f.byName) >= 1<<16 { // переполнение — начинаем пул заново
		f.byName = map[string]net.IP{}
		f.byIP = map[string]string{}
		f.next = 1
	}
	raw := fakeDNSBase + f.next
	f.next++
	ip := net.IPv4(byte(raw>>24), byte(raw>>16), byte(raw>>8), byte(raw)).To4()
	f.byName[name] = ip
	f.byIP[ip.String()] = name
	return ip
}

func (f *fakeDNS) name(ip net.IP) (string, bool) {
	f.mu.Lock()
	defer f.mu.Unlock()
	n, ok := f.byIP[ip.String()]
	return n, ok
}

// fakeAnswer отвечает на DNS-запрос: A получает фейковый адрес, остальные
// типы (AAAA, HTTPS/SVCB, TXT) — пустой ответ, чтобы приложение не ждало.
func fakeAnswer(q []byte) []byte {
	qend := questionEnd(q)
	if qend <= 12 {
		return servfail(q)
	}
	out := make([]byte, 12, 12+(qend-12)+16)
	out[0], out[1] = q[0], q[1]
	out[2] = 0x81                           // QR + RD
	out[3] = 0x80                           // RA, RCODE=NOERROR
	binary.BigEndian.PutUint16(out[4:6], 1) // QDCOUNT
	out = append(out, q[12:qend]...)

	qtype := binary.BigEndian.Uint16(q[qend-4 : qend-2])
	if qtype != 1 { // не A: NODATA
		return out
	}
	name := strings.ToLower(strings.TrimSuffix(dnsQName(q), "."))
	ip := dnsMap.alloc(name)
	binary.BigEndian.PutUint16(out[6:8], 1) // ANCOUNT
	out = append(out, 0xc0, 0x0c)           // имя = указатель на вопрос
	out = append(out, 0, 1, 0, 1)           // TYPE=A, CLASS=IN
	out = append(out, 0, 0, 0, 60)          // TTL 60
	out = append(out, 0, 4)                 // RDLENGTH
	out = append(out, ip...)
	return out
}

// fakeDest показывает, что CONNECT идёт на адрес нашего пула: inFake — адрес из
// 198.18.0.0/15, known — для него ещё есть имя.
func fakeDest(request []byte) (name string, inFake, known bool) {
	if len(request) < 10 || request[3] != 1 {
		return "", false, false
	}
	ip := net.IP(request[4:8])
	if ip[0] != 0xc6 || (ip[1] != 18 && ip[1] != 19) {
		return "", false, false
	}
	n, ok := dnsMap.name(ip)
	return n, true, ok
}

// isBogonDest: CONNECT на частный/служебный IPv4-адрес — заведомо не в интернет.
func isBogonDest(request []byte) bool {
	if len(request) < 10 || request[3] != 1 {
		return false
	}
	ip := net.IP(request[4:8])
	switch {
	case ip[0] == 0, ip[0] == 10, ip[0] == 127:
		return true
	case ip[0] == 169 && ip[1] == 254:
		return true
	case ip[0] == 172 && ip[1] >= 16 && ip[1] <= 31:
		return true
	case ip[0] == 192 && ip[1] == 168:
		return true
	case ip[0] == 100 && ip[1] >= 64 && ip[1] <= 127:
		return true
	}
	return false
}

// rewriteToName меняет в запросе адрес на имя (ATYP=DOMAIN), чтобы резолвил
// выходной узел Tor.
func rewriteToName(request []byte, name string) []byte {
	if len(request) < 10 || len(name) > 255 {
		return request
	}
	out := []byte{5, request[1], 0, 3, byte(len(name))}
	out = append(out, name...)
	return append(out, request[len(request)-2:]...)
}

// answerRCode — RCODE из DNS-ответа (-1, если это не ответ).
func answerRCode(ans []byte) int {
	if len(ans) < 4 || ans[2]&0x80 == 0 {
		return -1
	}
	return int(ans[3] & 0x0f)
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
	dnsFailOnce    sync.Once
	dnsFirstOnce   sync.Once
	udpFirstOnce   sync.Once
	udpDropOnce    sync.Once
	tcpFailOnce    sync.Once
	acceptFailOnce sync.Once
	tcpOKOnce      sync.Once
	socksConn      int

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

// stageStats — раз в полминуты сводка: видно, идут ли вообще соединения.
func stageStats() {
	statMu.Lock()
	defer statMu.Unlock()
	stage("stats|conn=%d|tcp=%d ok/%d fail|dns=%d ok/%d fail", socksConn, tcpOks, tcpErrs, dnsOks, dnsErrs)
}

// stage печатает машинную строку в лог приложения (редко: только факты отказов).
func stage(format string, args ...any) {
	fmt.Printf("STAGE|tor|"+format+"\n", args...)
}
