package torvpn

// Плоскость данных Tor: tun2socks (gVisor) подключается не к локальному
// релею-серверу, а к нашему Dialer напрямую. TCP уходит в Tor SOCKS по имени,
// UDP используется только для DNS — ответы отдаём из локального пула фейковых
// адресов (mapdns, как в hev-socks5-tunnel у Orbot).
//
// Релей-сервер убран: его accept-цикл и SOCKS-сервер были источником отказов
// (сбросы хендшейка, EMFILE, замолчавший листенер).

import (
	"bufio"
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"time"

	M "github.com/xjasonlyu/tun2socks/v2/metadata"
	"github.com/xjasonlyu/tun2socks/v2/proxy/proto"
)

// torProxy реализует proxy.Proxy (Dialer + Addr + Proto).
type torProxy struct {
	socks string
}

func (p *torProxy) Addr() string       { return p.socks }
func (p *torProxy) Proto() proto.Proto { return proto.Socks5 }

// DialContext возвращает «ленивое» соединение: tun2socks ждёт ответа всего 5 с
// (tcpConnectTimeout), а Tor со Snowflake строит схему дольше. Само соединение
// с Tor устанавливается при первой записи/чтении, уже без этого лимита.
func (p *torProxy) DialContext(_ context.Context, m *M.Metadata) (net.Conn, error) {
	host, ok := destHost(m)
	if !ok {
		statTCP(false)
		tcpBlockedOnce.Do(func() { stage("tcp|blocked|dst=%s", m.DestinationAddress()) })
		return nil, fmt.Errorf("tor: адрес %s недоступен (%s)", m.DestinationAddress(), host)
	}
	port := int(m.DstPort)
	statMu.Lock()
	connCount++
	statMu.Unlock()
	c := &lazyConn{
		remote: &net.TCPAddr{IP: net.IP(m.DstIP.AsSlice()), Port: port},
		ready:  make(chan struct{}),
		dial: func() (net.Conn, error) {
			conn, err := socksDial(p.socks, host, port, 30*time.Second)
			if err != nil && net.ParseIP(host) != nil {
				// Голый адрес мог не понравиться Tor (политика SOCKS). Повтор
				// по имени из последнего DNS-ответа — выходной узел резолвит сам.
				if name := nameForIP(host); name != "" && name != host {
					stageTCP("retry-name", name, port, err)
					conn, err = socksDial(p.socks, name, port, 30*time.Second)
				}
			}
			if err != nil {
				statTCP(false)
				stageTCP("dial-tor", host, port, err)
				return nil, err
			}
			statTCP(true)
			return conn, nil
		},
	}
	return c, nil
}

// DialUDP отвечает только на DNS. Остальной UDP (QUIC и прочее) молча
// отбрасывается — приложение откатывается на TCP, как и в Orbot.
func (p *torProxy) DialUDP(m *M.Metadata) (net.PacketConn, error) {
	if m.DstPort != 53 {
		statMu.Lock()
		udpDropped++
		statMu.Unlock()
		return nil, errors.New("tor: UDP не поддерживается (только DNS)")
	}
	c := &dnsConn{socks: p.socks, replies: make(chan []byte, 32)}
	if dst := m.UDPAddr(); dst != nil {
		c.dst = dst
	}
	return c, nil
}

// destHost превращает адрес назначения в имя: фейковый адрес из пула даёт имя,
// по которому его резолвит выходной узел Tor.
func destHost(m *M.Metadata) (string, bool) {
	if name, inFake, known := fakeAddr(m.DstIP); inFake {
		if !known {
			return "фейковый адрес без имени", false
		}
		return name, true
	}
	if isBogonAddr(m.DstIP) {
		return "локальный/подменённый адрес", false
	}
	if !m.DstIP.IsValid() {
		return "нет адреса", false
	}
	return m.DstIP.String(), true
}

// ───────────────────────── ленивое TCP-соединение ─────────────────────────

type lazyConn struct {
	remote net.Addr

	mu       sync.Mutex
	dial     func() (net.Conn, error)
	conn     net.Conn
	err      error
	tried    bool
	closed   bool
	deadline time.Time
	ready    chan struct{}
	upOnce   sync.Once
	downOnce sync.Once
}

// ensure устанавливает соединение с Tor. Блокируется только вызывающая
// сторона (чтение/запись), а Close во время dial не ждёт.
func (c *lazyConn) ensure() (net.Conn, error) {
	c.mu.Lock()
	if c.tried {
		ch := c.ready
		c.mu.Unlock()
		<-ch
		c.mu.Lock()
		defer c.mu.Unlock()
		return c.conn, c.err
	}
	c.tried = true
	dl := c.deadline
	c.mu.Unlock()

	conn, err := c.dial()

	c.mu.Lock()
	c.conn, c.err = conn, err
	closed := c.closed
	if !c.deadline.IsZero() {
		dl = c.deadline
	}
	c.mu.Unlock()

	if conn != nil {
		if closed {
			_ = conn.Close()
		} else if !dl.IsZero() {
			_ = conn.SetDeadline(dl)
		}
	}
	close(c.ready)
	return conn, err
}

func (c *lazyConn) Read(b []byte) (int, error) {
	conn, err := c.ensure()
	if err != nil {
		return 0, err
	}
	n, err := conn.Read(b)
	if n > 0 {
		c.downOnce.Do(func() { stage("tcp-first|down|dst=%s|len=%d", c.remote, n) })
	}
	return n, err
}

func (c *lazyConn) Write(b []byte) (int, error) {
	conn, err := c.ensure()
	if err != nil {
		return 0, err
	}
	n, err := conn.Write(b)
	if n > 0 {
		c.upOnce.Do(func() { stage("tcp-first|up|dst=%s|len=%d", c.remote, n) })
	}
	return n, err
}

func (c *lazyConn) Close() error {
	c.mu.Lock()
	c.closed = true
	conn := c.conn
	c.mu.Unlock()
	if conn == nil {
		return nil
	}
	return conn.Close()
}

func (c *lazyConn) LocalAddr() net.Addr  { return &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)} }
func (c *lazyConn) RemoteAddr() net.Addr { return c.remote }

func (c *lazyConn) SetDeadline(t time.Time) error {
	c.mu.Lock()
	c.deadline = t
	conn := c.conn
	c.mu.Unlock()
	if conn != nil {
		return conn.SetDeadline(t)
	}
	return nil
}

func (c *lazyConn) SetReadDeadline(t time.Time) error  { return c.SetDeadline(t) }
func (c *lazyConn) SetWriteDeadline(t time.Time) error { return c.SetDeadline(t) }

// ───────────────────────────── DNS (mapdns) ─────────────────────────────

// dnsConn — net.PacketConn для одного UDP-потока к DNS: запрос превращаем в
// фейковый ответ локально, ответ отдаём через ReadFrom.
type dnsConn struct {
	socks   string
	dst     *net.UDPAddr
	replies chan []byte
	once    sync.Once

	mu sync.Mutex
	rd time.Time
}

func (c *dnsConn) WriteTo(b []byte, _ net.Addr) (int, error) {
	q := append([]byte(nil), b...)
	// Резолв идёт в Tor, поэтому отвечаем асинхронно: WriteTo не должен
	// держать поток gVisor.
	go func() {
		ans, real := resolveDNS(c.socks, q)
		stageDNS(q, ans, real)
		select {
		case c.replies <- ans:
		default: // очередь переполнена — запрос потерян, клиент повторит
		}
	}()
	return len(b), nil
}

// resolveDNS отвечает реальными адресами: тот же запрос уходит DNS-over-TCP
// к 9.9.9.9 через Tor SOCKS. Приложения отказываются соединяться с адресами из
// резервных диапазонов (так было с mapdns 198.18/15 — DNS отвечал, а TCP не
// открывался), поэтому фейковый адрес — только запасной путь.
func resolveDNS(socks string, q []byte) ([]byte, bool) {
	// DDR обещает шифрованный DNS, которого у нас нет: Android полезет на
	// :853, получит отказ и сочтёт сеть битой. Отвечаем NODATA сразу.
	if strings.EqualFold(dnsQName(q), "_dns.resolver.arpa") {
		statDNS(true)
		return nodata(q), true
	}
	if ans := cacheGet(q); ans != nil {
		statDNS(true)
		return ans, true
	}
	var lastErr string
	for _, attempt := range []struct {
		name    string
		timeout time.Duration
		fn      func(string, []byte, time.Duration) ([]byte, error)
	}{
		{"doh", 12 * time.Second, dnsDoH},
		{"tcp53", 8 * time.Second, dnsOverTor},
	} {
		ans, err := attempt.fn(socks, q, attempt.timeout)
		if err == nil {
			cachePut(q, ans)
			statDNS(true)
			return ans, true
		}
		lastErr = attempt.name + ": " + err.Error()
	}
	statDNS(false)
	dnsFailOnce.Do(func() { stage("dns|fail|q=%s|%s", dnsQName(q), lastErr) })
	return fakeAnswer(q), false
}

// dnsDoH — DNS-over-HTTPS (RFC 8484) через Tor SOCKS: порт 443 выходы Tor
// пускают всегда, а 53 часто закрыт политикой выхода.
func dnsDoH(socks string, q []byte, timeout time.Duration) ([]byte, error) {
	const server = "cloudflare-dns.com"
	c, err := socksDial(socks, server, 443, timeout)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(timeout))
	tc := tls.Client(c, &tls.Config{ServerName: server, MinVersion: tls.VersionTLS12})
	if err := tc.Handshake(); err != nil {
		return nil, err
	}
	head := "POST /dns-query HTTP/1.1\r\nHost: " + server + "\r\n" +
		"Accept: application/dns-message\r\nContent-Type: application/dns-message\r\n" +
		"Content-Length: " + strconv.Itoa(len(q)) + "\r\nConnection: close\r\n\r\n"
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
	if length < 12 || length > 65535 {
		return nil, errors.New("doh: нет Content-Length")
	}
	ans := make([]byte, length)
	if _, err := io.ReadFull(br, ans); err != nil {
		return nil, err
	}
	if ans[0] != q[0] || ans[1] != q[1] || ans[2]&0x80 == 0 {
		return nil, errors.New("doh: ответ не на наш запрос")
	}
	switch answerRCode(ans) {
	case 0, 3:
		return ans, nil
	}
	return nil, fmt.Errorf("doh: rcode=%d", answerRCode(ans))
}

// dnsOverTor: один запрос по TCP (RFC 1035, 2-байтовая длина) через Tor SOCKS.
func dnsOverTor(socks string, q []byte, timeout time.Duration) ([]byte, error) {
	c, err := socksDial(socks, "9.9.9.9", 53, timeout)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(timeout))
	msg := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(msg, uint16(len(q)))
	copy(msg[2:], q)
	if _, err := c.Write(msg); err != nil {
		return nil, err
	}
	l := make([]byte, 2)
	if _, err := io.ReadFull(c, l); err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(l))
	if n == 0 || n > 65535 {
		return nil, errors.New("dns: размер ответа")
	}
	ans := make([]byte, n)
	if _, err := io.ReadFull(c, ans); err != nil {
		return nil, err
	}
	if len(ans) < 12 || ans[2]&0x80 == 0 || ans[0] != q[0] || ans[1] != q[1] {
		return nil, errors.New("dns: ответ не на наш запрос")
	}
	switch answerRCode(ans) {
	case 0, 3: // NOERROR, NXDOMAIN
		return ans, nil
	}
	return nil, fmt.Errorf("dns: rcode=%d", answerRCode(ans))
}

// Кэш ответов: имя -> пакет, чтобы не строить соединение Tor на каждый запрос.
type dnsCacheEntry struct {
	q  []byte
	at time.Time
}

var (
	dnsCacheMu sync.Mutex
	dnsCache   = map[string]dnsCacheEntry{}
)

func cacheKey(q []byte) string {
	if len(q) < 12 {
		return ""
	}
	end := questionEnd(q)
	if end <= 12 || end > len(q) {
		return ""
	}
	return strings.ToLower(string(q[12:end]))
}

func cacheGet(q []byte) []byte {
	key := cacheKey(q)
	if key == "" {
		return nil
	}
	dnsCacheMu.Lock()
	defer dnsCacheMu.Unlock()
	e, ok := dnsCache[key]
	if !ok || time.Since(e.at) > time.Minute {
		return nil
	}
	ans := append([]byte(nil), e.q...)
	if len(ans) >= 2 && len(q) >= 2 {
		ans[0], ans[1] = q[0], q[1] // ID у каждого запроса свой
	}
	return ans
}

func cachePut(q, ans []byte) {
	key := cacheKey(q)
	if key == "" {
		return
	}
	dnsCacheMu.Lock()
	if len(dnsCache) > 4096 {
		dnsCache = map[string]dnsCacheEntry{}
		ipNames = map[string]string{}
	}
	dnsCache[key] = dnsCacheEntry{q: append([]byte(nil), ans...), at: time.Now()}
	name := strings.ToLower(strings.TrimSuffix(dnsQName(q), "."))
	for _, ip := range answerA(ans) {
		ipNames[ip] = name
	}
	dnsCacheMu.Unlock()
}

// ipNames — обратная карта: адрес → имя из последних ответов. Нужна, чтобы
// повторить CONNECT по имени, если Tor отказал на голый IP.
var ipNames = map[string]string{}

func nameForIP(ip string) string {
	dnsCacheMu.Lock()
	defer dnsCacheMu.Unlock()
	return ipNames[ip]
}

// answerA достаёт IPv4-адреса из секции ответов.
func answerA(ans []byte) []string {
	qend := questionEnd(ans)
	if qend <= 12 || qend > len(ans) {
		return nil
	}
	an := int(binary.BigEndian.Uint16(ans[6:8]))
	i := qend
	var out []string
	for n := 0; n < an && i+10 <= len(ans); n++ {
		if ans[i]&0xc0 == 0xc0 {
			i += 2
		} else {
			for i < len(ans) && ans[i] != 0 {
				i += 1 + int(ans[i])
			}
			i++
		}
		if i+10 > len(ans) {
			return out
		}
		typ := binary.BigEndian.Uint16(ans[i : i+2])
		rdlen := int(binary.BigEndian.Uint16(ans[i+8 : i+10]))
		i += 10
		if i+rdlen > len(ans) {
			return out
		}
		if typ == 1 && rdlen == 4 {
			out = append(out, net.IP(ans[i:i+4]).String())
		}
		i += rdlen
	}
	return out
}

func (c *dnsConn) ReadFrom(b []byte) (int, net.Addr, error) {
	c.mu.Lock()
	dl := c.rd
	c.mu.Unlock()
	var timeout <-chan time.Time
	if !dl.IsZero() {
		d := time.Until(dl)
		if d <= 0 {
			return 0, nil, timeoutErr{}
		}
		timer := time.NewTimer(d)
		defer timer.Stop()
		timeout = timer.C
	}
	select {
	case ans, ok := <-c.replies:
		if !ok {
			return 0, nil, io.EOF
		}
		return copy(b, ans), c.dst, nil
	case <-timeout:
		return 0, nil, timeoutErr{}
	}
}

func (c *dnsConn) Close() error {
	c.once.Do(func() { close(c.replies) })
	return nil
}

func (c *dnsConn) LocalAddr() net.Addr              { return &net.UDPAddr{IP: net.IPv4zero} }
func (c *dnsConn) SetDeadline(t time.Time) error    { return c.SetReadDeadline(t) }
func (c *dnsConn) SetWriteDeadline(time.Time) error { return nil }
func (c *dnsConn) SetReadDeadline(t time.Time) error {
	c.mu.Lock()
	c.rd = t
	c.mu.Unlock()
	return nil
}

type timeoutErr struct{}

func (timeoutErr) Error() string   { return "i/o timeout" }
func (timeoutErr) Timeout() bool   { return true }
func (timeoutErr) Temporary() bool { return true }

// fakeDNS — пул адресов 198.18.0.0/15 под имена, как mapdns в hev-socks5-tunnel
// (его использует Orbot). Имя резолвит выходной узел Tor при CONNECT, поэтому
// DNS не зависит от готовности Tor и не умирает от SERVFAIL/NOTIMP.
//
// 100.64.0.0/10 — диапазон mapdns из рабочего 8vpn: адреса из него
// приложения принимают и пытаются соединяться.
const fakeDNSBase = 0x64400000 // 100.64.0.0

type fakeDNS struct {
	mu     sync.Mutex
	byName map[string]netip.Addr
	byIP   map[string]string
	next   uint32
}

var dnsMap = &fakeDNS{byName: map[string]netip.Addr{}, byIP: map[string]string{}, next: 1}

func (f *fakeDNS) alloc(name string) netip.Addr {
	f.mu.Lock()
	defer f.mu.Unlock()
	if ip, ok := f.byName[name]; ok {
		return ip
	}
	if len(f.byName) >= 1<<16 { // переполнение — начинаем пул заново
		f.byName = map[string]netip.Addr{}
		f.byIP = map[string]string{}
		f.next = 1
	}
	raw := fakeDNSBase + f.next
	f.next++
	var b [4]byte
	binary.BigEndian.PutUint32(b[:], raw)
	ip := netip.AddrFrom4(b)
	f.byName[name] = ip
	f.byIP[ip.String()] = name
	return ip
}

func (f *fakeDNS) name(ip netip.Addr) (string, bool) {
	f.mu.Lock()
	defer f.mu.Unlock()
	n, ok := f.byIP[ip.String()]
	return n, ok
}

// fakeAddr: inFake — адрес из пула, known — для него ещё есть имя.
func fakeAddr(ip netip.Addr) (name string, inFake, known bool) {
	if !ip.Is4() {
		return "", false, false
	}
	b := ip.As4()
	if b[0] != 100 || b[1] < 64 || b[1] > 127 {
		return "", false, false
	}
	n, ok := dnsMap.name(ip)
	return n, true, ok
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
	out = append(out, ip.AsSlice()...)
	return out
}

// answerRCode — RCODE из DNS-ответа (-1, если это не ответ).
func answerRCode(ans []byte) int {
	if len(ans) < 4 || ans[2]&0x80 == 0 {
		return -1
	}
	return int(ans[3] & 0x0f)
}

// nodata отвечает пустым ответом (rcode 0, ответов 0), сохраняя ID и вопрос.
func nodata(q []byte) []byte {
	qend := questionEnd(q)
	if qend <= 12 {
		return servfail(q)
	}
	out := make([]byte, 12, 12+(qend-12))
	out[0], out[1] = q[0], q[1]
	out[2] = 0x81
	out[3] = 0x80
	binary.BigEndian.PutUint16(out[4:6], 1)
	return append(out, q[12:qend]...)
}

// servfail отвечает на запрос SERVFAIL, сохраняя ID и секцию вопроса.
func servfail(q []byte) []byte {
	out := make([]byte, 12)
	copy(out, []byte{0, 0, 0x81, 0x82, 0, 1, 0, 0, 0, 0, 0, 0})
	if len(q) >= 2 {
		out[0], out[1] = q[0], q[1]
	}
	if len(q) > 12 {
		if end := questionEnd(q); end > 12 && end <= len(q) {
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

// dnsQName печатает имя из вопроса.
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

// ───────────────────────────── SOCKS к Tor ─────────────────────────────

// socksDial открывает TCP через Tor SOCKS. Имя (а не адрес) отправляем как
// ATYP=DOMAIN, чтобы резолвил выходной узел.
//
// Повторы не лишние: Tor иногда закрывает только что принятое SOCKS-соединение
// без ответа (мгновенный EOF), а следующее обслуживает нормально. Без повтора
// приложение получает RST на первую же попытку и считает, что сети нет.
func socksDial(torSocks, host string, port int, timeout time.Duration) (net.Conn, error) {
	var last error
	for attempt := 1; attempt <= 3; attempt++ {
		c, err := socksDialOnce(torSocks, host, port, timeout)
		if err == nil {
			if attempt > 1 {
				stage("socks|ok|dst=%s:%d|attempt=%d", host, port, attempt)
			}
			return c, nil
		}
		last = err
		if attempt < 3 {
			time.Sleep(time.Duration(attempt) * 300 * time.Millisecond)
		}
	}
	return nil, fmt.Errorf("%w (3 попытки)", last)
}

func socksDialOnce(torSocks, host string, port int, timeout time.Duration) (net.Conn, error) {
	c, err := net.DialTimeout("tcp", torSocks, timeout)
	if err != nil {
		return nil, fmt.Errorf("socks: нет связи с Tor (%s): %w", torSocks, err)
	}
	_ = c.SetDeadline(time.Now().Add(timeout))
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		c.Close()
		return nil, err
	}
	g := make([]byte, 2)
	if _, err := io.ReadFull(c, g); err != nil || g[0] != 5 || g[1] != 0 {
		c.Close()
		if err == nil {
			err = fmt.Errorf("socks: приветствие % x", g)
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
		if len(host) == 0 || len(host) > 255 {
			c.Close()
			return nil, errors.New("socks: плохое имя")
		}
		req = append([]byte{5, 1, 0, 3, byte(len(host))}, host...)
	}
	req = append(req, byte(port>>8), byte(port))
	if _, err := c.Write(req); err != nil {
		c.Close()
		return nil, err
	}
	rep := make([]byte, 4)
	if n, err := io.ReadFull(c, rep); err != nil {
		c.Close()
		if n == 0 {
			return nil, fmt.Errorf("socks: Tor закрыл соединение без ответа (EOF) на %s:%d", host, port)
		}
		return nil, fmt.Errorf("socks: ответ % x: %w", rep[:n], err)
	}
	if err := discardAddr(c, rep[3]); err != nil {
		c.Close()
		return nil, err
	}
	if rep[1] != 0 {
		c.Close()
		return nil, fmt.Errorf("socks: connect rep=%d", rep[1])
	}
	_ = c.SetDeadline(time.Time{})
	return c, nil
}

func discardAddr(c net.Conn, atyp byte) error {
	var n int
	switch atyp {
	case 1:
		n = 4 + 2
	case 4:
		n = 16 + 2
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return err
		}
		n = int(l[0]) + 2
	default:
		return errors.New("socks: bad atyp")
	}
	b := make([]byte, n)
	_, err := io.ReadFull(c, b)
	return err
}

// ───────────────────────────── адреса и логи ─────────────────────────────

func isBogonAddr(ip netip.Addr) bool {
	if ip.Is4() {
		b := ip.As4()
		switch {
		case b[0] == 0, b[0] == 10, b[0] == 127:
			return true
		case b[0] == 169 && b[1] == 254:
			return true
		case b[0] == 172 && b[1] >= 16 && b[1] <= 31:
			return true
		case b[0] == 192 && b[1] == 168:
			return true
		case b[0] == 100 && b[1] >= 64 && b[1] <= 127:
			return true
		}
		return false
	}
	return ip.IsLoopback() || ip.IsLinkLocalUnicast() || ip.IsUnspecified()
}

var (
	tcpBlockedOnce            sync.Once
	dnsFailOnce               sync.Once
	statMu                    sync.Mutex
	tcpTries, tcpOks, tcpErrs int
	dnsTries, dnsOks, dnsErrs int
	udpDropped                int
	connCount                 int

	dnsLogMu    sync.Mutex
	dnsLogCount int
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
}

// stageDNS печатает строку на каждый DNS-запрос (первые 20 и потом каждый
// десятый): видно, что именно спрашивает приложение.
func stageDNS(q, ans []byte, real bool) {
	dnsLogMu.Lock()
	dnsLogCount++
	n := dnsLogCount
	dnsLogMu.Unlock()
	if n > 20 && n%10 != 0 {
		return
	}
	kind := "dns|fake"
	if real {
		kind = "dns|ok"
	}
	stage("%s|q=%s|rcode=%d|len=%d", kind, dnsQName(q), answerRCode(ans), len(ans))
}

// stageStats — раз в 10 секунд сводка: видно, доходят ли пакеты приложений до
// TUN и что с ними делает ядро.
func stageStats(tunName string) {
	statMu.Lock()
	defer statMu.Unlock()
	stage("stats|conn=%d|tcp=%d ok/%d fail|dns=%d ok/%d fail|udp-drop=%d|tun=%.10s|tun-rx=%d",
		connCount, tcpOks, tcpErrs, dnsOks, dnsErrs, udpDropped, tunName, tunRx(tunName))
}

// stage печатает машинную строку в лог приложения.
func stage(format string, args ...any) {
	fmt.Printf("STAGE|tor|"+format+"\n", args...)
}

func stageTCP(kind, host string, port int, err error) {
	if err != nil {
		stage("tcp|%s|dst=%s:%d|%v", kind, host, port, err)
		return
	}
	stage("tcp|%s|dst=%s:%d", kind, host, port)
}
