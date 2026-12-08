// Package carrier connects the Unitt frame layer to a concrete byte channel.
package carrier

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/provider"
	"github.com/unitt/unitt/internal/turn"
	"github.com/unitt/unitt/internal/wrtc"
)

// Channel carries already framed messages.
type Channel interface {
	Send(ctx context.Context, p []byte) error
	Recv(ctx context.Context) ([]byte, error)
	Close() error
}

type Options struct {
	Providers *provider.Registry
	DeviceID  string
}

func Dial(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	ch, err := dial(ctx, p, opt)
	if err == nil && p.Provider == config.ProviderVKTeams {
		// Канал на этих кредах поднялся — снимаем пометку «на проверке».
		provider.ConfirmTeams()
	}
	return ch, err
}

func dial(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	p.Defaults()
	switch p.Carrier {
	case "", config.CarrierTurn:
		return dialTURN(ctx, p, opt)
	case config.CarrierWebRTC:
		return dialWebRTC(ctx, p)
	case config.CarrierDirect:
		return dialDirect(ctx, p)
	case config.CarrierS3:
		return dialS3(ctx, p)
	case config.CarrierTelemost, config.CarrierYadocs, config.CarrierBoards,
		config.CarrierMailru, config.CarrierCups, config.CarrierAvito, config.CarrierVolga:
		return dialRoom(ctx, p)
	case config.CarrierOneme:
		return nil, fmt.Errorf("carrier: oneme/MAX WebRTC needs a live MAX call; use provider=max with carrier=turn")
	default:
		return nil, fmt.Errorf("carrier: unknown %q", p.Carrier)
	}
}

// dialWebRTC поднимает DataChannel поверх TCP-сигналинга к серверу.
// Шифрование даёт DTLS-SCTP, пароль проверяется обычным AUTH выше.
func dialWebRTC(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(p.Server.Port))
	return wrtc.Dial(ctx, host, 20*time.Second)
}

func dialDirect(ctx context.Context, p config.Profile) (Channel, error) {
	host := net.JoinHostPort(p.Server.Host, strconv.Itoa(PeerPort(p)))
	transport := strings.ToLower(p.Transport)
	if transport == "tls" && (p.Obfs == "" || p.Obfs == "none" || p.Server.Password == "") {
		// Серверного TLS-терминатора нет (и у qWDTT его нет для direct):
		// без obfs+пароля AUTH ушёл бы открытым текстом. Требуем шифрование.
		return nil, errors.New("carrier: transport=tls needs obfs + connection password (or use tcp)")
	}
	if transport == "tcp" || transport == "tls" {
		d := net.Dialer{Timeout: 10 * time.Second}
		c, err := d.DialContext(ctx, "tcp", host)
		if err != nil {
			return nil, err
		}
		return &streamConn{conn: c}, nil
	}
	d := net.Dialer{Timeout: 10 * time.Second}
	c, err := d.DialContext(ctx, "udp", host)
	if err != nil {
		return nil, err
	}
	if p.Obfs != "" && p.Obfs != "none" && p.Server.Password != "" {
		w, r, err := newObfsPair(p)
		if err != nil {
			c.Close()
			return nil, err
		}
		return &obfsDatagramConn{conn: c, wrap: w, unwrap: r}, nil
	}
	return &datagramConn{conn: c}, nil
}

type obfsDatagramConn struct {
	conn   net.Conn
	wrap   *obfs.Session
	unwrap *obfs.Session
}

func (o *obfsDatagramConn) Send(_ context.Context, p []byte) error {
	b, err := o.wrap.Wrap(p)
	if err != nil {
		return err
	}
	_, err = o.conn.Write(b)
	return err
}

func (o *obfsDatagramConn) Recv(ctx context.Context) ([]byte, error) {
	buf := make([]byte, 65536)
	for {
		if dl, ok := ctx.Deadline(); ok {
			_ = o.conn.SetReadDeadline(dl)
		} else {
			_ = o.conn.SetReadDeadline(time.Time{})
		}
		n, err := o.conn.Read(buf)
		if err != nil {
			return nil, err
		}
		out, err := o.unwrap.Unwrap(buf[:n])
		if err != nil {
			if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
				continue
			}
			return nil, err
		}
		return out, nil
	}
}

func (o *obfsDatagramConn) Close() error { return o.conn.Close() }

type datagramConn struct{ conn net.Conn }

func (d *datagramConn) Send(_ context.Context, p []byte) error {
	_, err := d.conn.Write(p)
	return err
}
func (d *datagramConn) Recv(ctx context.Context) ([]byte, error) {
	if dl, ok := ctx.Deadline(); ok {
		_ = d.conn.SetReadDeadline(dl)
	}
	buf := make([]byte, 65536)
	n, err := d.conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}
func (d *datagramConn) Close() error { return d.conn.Close() }

type streamConn struct {
	conn    net.Conn
	writeMu sync.Mutex
	buf     [65536]byte
}

func (s *streamConn) Send(_ context.Context, p []byte) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	var l [2]byte
	l[0], l[1] = byte(len(p)>>8), byte(len(p))
	if _, err := s.conn.Write(l[:]); err != nil {
		return err
	}
	_, err := s.conn.Write(p)
	return err
}
func (s *streamConn) Recv(ctx context.Context) ([]byte, error) {
	if dl, ok := ctx.Deadline(); ok {
		_ = s.conn.SetReadDeadline(dl)
	}
	h := make([]byte, 2)
	if _, err := readFull(s.conn, h); err != nil {
		return nil, err
	}
	n := int(h[0])<<8 | int(h[1])
	if n > len(s.buf) {
		return nil, errors.New("carrier: frame too large")
	}
	if _, err := readFull(s.conn, s.buf[:n]); err != nil {
		return nil, err
	}
	return append([]byte(nil), s.buf[:n]...), nil
}
func (s *streamConn) Close() error { return s.conn.Close() }

func readFull(c net.Conn, b []byte) (int, error) {
	read := 0
	for read < len(b) {
		n, err := c.Read(b[read:])
		read += n
		if err != nil {
			return read, err
		}
	}
	return read, nil
}

type turnChannel struct {
	client    *turn.Client
	peer      *net.UDPAddr
	wrap      *obfs.Session
	unwrap    *obfs.Session
	done      chan struct{}
	closeOnce sync.Once
}

func newObfsPair(p config.Profile) (*obfs.Session, *obfs.Session, error) {
	// Соль из профиля (по умолчанию WDTT) — единый знаменатель со всеми
	// examples (qWDTT/MRTT/CSQTT/turnplus): их серверы знают только свою.
	// Наш сервер принимает все соли, старые клиенты продолжают работать.
	key := obfs.DeriveKey(p.Server.Password, obfs.SaltFor(p.WrapSalt))
	var srtp []byte
	if p.Obfs == obfs.ModeSRTP {
		srtp = obfs.DeriveSRTP(p.Server.Password, obfs.SaltUnitt)
	}
	unified := strings.EqualFold(p.Obfs, obfs.ModeUnified)
	w, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs), Unified: unified})
	if err != nil {
		return nil, nil, err
	}
	r, err := obfs.New(obfs.Config{Key: key, SRTPKey: srtp, Mode: firstMode(p.Obfs), Unified: unified})
	if err != nil {
		return nil, nil, err
	}
	// Клиент сообщает о расширениях marker-битом; собеседник отвечает, и
	// запись переключается сама (Link).
	w.OfferExtension()
	r.Link(w)
	return w, r, nil
}

// prepareTURN получает TURN-креды провайдера и peer-адрес сервера.
func prepareTURN(ctx context.Context, p config.Profile, opt Options) (turn.Credentials, *net.UDPAddr, provider.Invite, error) {
	var creds turn.Credentials
	reg := opt.Providers
	if reg == nil {
		reg = provider.NewRegistry()
	}
	prov := p.Provider
	if p.AuthMode == "hashes" && prov == config.ProviderVK {
		prov = config.ProviderVKAnon
	}
	if p.AuthMode == "account" && prov == config.ProviderVKAnon {
		prov = config.ProviderVK
	}
	inv := provider.Invite{
		Raw:       p.Invite,
		Provider:  prov,
		VKToken:   p.VKAccessToken,
		MAXToken:  p.MAXToken,
		MAXGroup:  p.Invite,
		JitsiRoom: p.JitsiRoom,
		DeviceID:  opt.DeviceID,
		TurnURLs:  p.TurnURLs,
		TurnUser:  p.TurnUser,
		TurnPass:  p.TurnPass,
	}
	creds, err := reg.Credentials(ctx, inv)
	if err != nil {
		return creds, nil, inv, err
	}
	peer := &net.UDPAddr{IP: net.ParseIP(p.Server.Host), Port: PeerPort(p)}
	if peer.IP == nil {
		ips, err := net.DefaultResolver.LookupHost(ctx, p.Server.Host)
		if err != nil || len(ips) == 0 {
			return creds, nil, inv, fmt.Errorf("carrier: resolve peer: %w", err)
		}
		peer.IP = net.ParseIP(ips[0])
	}
	if len(creds.URLs) == 0 {
		return creds, nil, inv, errors.New("turn: no urls")
	}
	return creds, peer, inv, nil
}

// DialWorker поднимает один дополнительный TURN-канал с теми же кредами.
// Используется wg-режимом для группы DTLS-потоков.
func DialWorker(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	creds, peer, inv, err := prepareTURN(ctx, p, opt)
	if err != nil {
		return nil, err
	}
	return openTURNWorker(ctx, p, creds, peer, inv, 0)
}

func dialTURN(ctx context.Context, p config.Profile, opt Options) (Channel, error) {
	creds, peer, inv, err := prepareTURN(ctx, p, opt)
	if err != nil {
		return nil, err
	}
	first, err := openTURNWorker(ctx, p, creds, peer, inv, 5)
	if err != nil {
		return nil, err
	}
	// qWDTT-группа воркеров: первый канал нужен сразу (auth не ждёт),
	// остальные дозаводятся в фоне и подключаются к диспетчеру.
	n := PlannedWorkers(p)
	if p.Mode != config.ModeRaw || n <= 1 {
		return first, nil
	}
	wctx, cancel := context.WithCancel(ctx)
	m := newMultiChannel(first, n, cancel)
	go func() {
		for i := 1; i < n; i++ {
			if wctx.Err() != nil {
				return
			}
			// Стаггеринг аллокаций, как allocateGate в qWDTT: не выжигать
			// квоту VK пачкой одновременных Allocate.
			time.Sleep(200 * time.Millisecond)
			c, err := openTURNWorker(wctx, p, creds, peer, inv, 0)
			if err != nil {
				continue
			}
			m.add(c)
		}
	}()
	return m, nil
}

// plannedWorkers — сколько потоков открывать. VK даёт аккаунту квоту около
// 10 аллокаций на ссылку; qWDTT по умолчанию держит 8 на ссылку. Для анонимных
// хешей оставляем запрошенное число.
func PlannedWorkers(p config.Profile) int {
	n := p.Workers
	if n < 1 {
		n = 1
	}
	if strings.EqualFold(p.AuthMode, "account") {
		hashes := len(splitInvites(p.Invite))
		if hashes < 1 {
			hashes = 1
		}
		// VK нестабильно даёт 8 аллокаций на креды звонка; 4 оставляют запас,
		// иначе первый же запуск после смены режима ловит 486.
		if max := 4 * hashes; n > max {
			n = max
		}
	}
	if n > 32 {
		n = 32
	}
	return n
}

func splitInvites(s string) []string {
	return strings.FieldsFunc(s, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
	})
}

// openTURNWorker поднимает один TURN-канал: Dial → Allocate → Bind peer.
func openTURNWorker(ctx context.Context, p config.Profile, creds turn.Credentials, peer *net.UDPAddr, inv provider.Invite, quotaAttempts int) (*turnChannel, error) {
	for attempt := 0; ; attempt++ {
		tc, lastErr := allocateTURN(ctx, p, creds, peer, inv)
		if tc == nil {
			// 486 Quota — у VK ещё живы аллокации прошлой сессии. qWDTT
			// ждёт с нарастающей паузой, а не падает сразу.
			if !isQuotaErr(lastErr) || attempt >= quotaAttempts {
				return nil, lastErr
			}
			delay := time.Duration(1<<uint(attempt)) * 2 * time.Second
			fmt.Printf("STAGE|turn|quota|retry=%d|delay=%s\n", attempt+1, delay)
			select {
			case <-ctx.Done():
				return nil, ctx.Err()
			case <-time.After(delay):
			}
			continue
		}
		return finishTURNWorker(p, tc, peer)
	}
}

func isQuotaErr(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "quota") || strings.Contains(err.Error(), "486")
}

// allocateTURN пробует все TURN URL/транспорты и возвращает готовый клиент.
func allocateTURN(ctx context.Context, p config.Profile, creds turn.Credentials, peer *net.UDPAddr, inv provider.Invite) (*turn.Client, error) {
	// Как в qWDTT: если UDP до TURN-relay душится оператором, пробуем TCP.
	transports := []string{p.Transport}
	if t := strings.ToLower(strings.TrimSpace(p.Transport)); t == "" || t == "udp" {
		transports = append(transports, "tcp")
	}
	var lastErr error
	for _, tr := range transports {
		for _, rawURL := range creds.URLs {
			single := creds
			single.URLs = []string{rawURL}
			c, err := turn.Dial(ctx, single, turn.Options{Transport: tr})
			if err != nil {
				lastErr = err
				continue
			}
			if err := c.Allocate(ctx); err != nil {
				c.Close()
				lastErr = err
				if isAuthFailure(err) {
					provider.VKInvalidate(inv)
				}
				continue
			}
			if err := c.Bind(ctx, peer); err != nil {
				c.Close()
				lastErr = err
				continue
			}
			return c, nil
		}
	}
	if lastErr == nil {
		lastErr = errors.New("turn: all endpoints failed")
	}
	return nil, lastErr
}

func finishTURNWorker(p config.Profile, tc *turn.Client, peer *net.UDPAddr) (*turnChannel, error) {
	var w, r *obfs.Session
	if p.Mode != config.ModeWarp {
		var err error
		w, r, err = newObfsPair(p)
		if err != nil {
			tc.Close()
			return nil, err
		}
	}
	done := make(chan struct{})
	go func() {
		t := time.NewTicker(60 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-done:
				return
			case <-t.C:
				rCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
				if err := tc.Refresh(rCtx); err != nil {
					log.Printf("turn: refresh: %v", err)
				}
				cancel()
			}
		}
	}()
	return &turnChannel{client: tc, peer: peer, wrap: w, unwrap: r, done: done}, nil
}

// chunkSize — сколько пакетов подряд гнать через один воркер до переключения.
// Мельче для мелких пакетов, крупнее для больших: меньше reorder на relay.
func chunkSize(n int) int {
	switch {
	case n > 1100:
		return 64
	case n >= 701:
		return 24
	case n >= 301:
		return 8
	case n >= 101:
		return 3
	default:
		return 1
	}
}

type workerStat struct {
	up   atomic.Int64
	down atomic.Int64
}

type recvMsg struct {
	p   []byte
	err error
}

// multiChannel — диспетчер qWDTT-типа: отправка chunk-affinity по воркерам,
// приём fan-in, счётчики по каждому потоку.
type multiChannel struct {
	mu        sync.Mutex
	workers   []Channel
	stats     []*workerStat
	dead      int
	planned   int
	prime     []byte
	sendIdx   int
	cur       int
	chunk     int
	recvCh    chan recvMsg
	closed    chan struct{}
	closeOnce sync.Once
	cancel    context.CancelFunc
}

func newMultiChannel(first Channel, planned int, cancel context.CancelFunc) *multiChannel {
	m := &multiChannel{
		recvCh:  make(chan recvMsg, 64),
		closed:  make(chan struct{}),
		planned: planned,
		cancel:  cancel,
	}
	fmt.Printf("STAGE|disp|planned=%d\n", planned)
	m.add(first)
	go m.statsLoop()
	return m
}

func (m *multiChannel) add(w Channel) {
	m.mu.Lock()
	idx := len(m.workers)
	m.workers = append(m.workers, w)
	st := &workerStat{}
	m.stats = append(m.stats, st)
	prime := m.prime
	ready := len(m.workers)
	planned := m.planned
	m.mu.Unlock()
	if idx > 0 && prime != nil {
		_ = w.Send(context.Background(), prime)
	}
	go m.pump(w, st)
	fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
}

func (m *multiChannel) pump(w Channel, st *workerStat) {
	for {
		p, err := w.Recv(context.Background())
		if err != nil {
			m.mu.Lock()
			m.dead++
			m.mu.Unlock()
			select {
			case m.recvCh <- recvMsg{err: err}:
			case <-m.closed:
			}
			return
		}
		st.down.Add(int64(len(p)))
		select {
		case m.recvCh <- recvMsg{p: p}:
		case <-m.closed:
			return
		}
	}
}

func (m *multiChannel) Send(ctx context.Context, p []byte) error {
	m.mu.Lock()
	n := len(m.workers)
	if n == 0 {
		m.mu.Unlock()
		return errors.New("carrier: no workers")
	}
	if m.chunk <= 0 {
		m.cur = (m.cur + 1) % n
		m.chunk = chunkSize(len(p))
	}
	idx := m.cur % n
	m.chunk--
	w := m.workers[idx]
	st := m.stats[idx]
	workers := m.workers
	stats := m.stats
	m.mu.Unlock()
	if err := w.Send(ctx, p); err == nil {
		st.up.Add(int64(len(p)))
		return nil
	}
	for i := 1; i < len(workers); i++ {
		j := (idx + i) % len(workers)
		if err := workers[j].Send(ctx, p); err == nil {
			stats[j].up.Add(int64(len(p)))
			return nil
		}
	}
	return errors.New("carrier: all workers failed")
}

func (m *multiChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		select {
		case r := <-m.recvCh:
			if r.err != nil {
				m.mu.Lock()
				all := m.dead >= len(m.workers)
				m.mu.Unlock()
				if all {
					return nil, r.err
				}
				continue
			}
			return r.p, nil
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-m.closed:
			return nil, errors.New("carrier: closed")
		}
	}
}

// Prime рассылает AUTH остальным воркерам после RAWCONF, чтобы сервер
// зарегистрировал их в raw-роутере (первый пакет каждого потока).
func (m *multiChannel) Prime(ctx context.Context, auth []byte) error {
	m.mu.Lock()
	m.prime = append([]byte(nil), auth...)
	extras := append([]Channel(nil), m.workers...)
	m.mu.Unlock()
	for _, w := range extras[1:] {
		_ = w.Send(ctx, auth)
	}
	return nil
}

func (m *multiChannel) statsLoop() {
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-m.closed:
			return
		case <-t.C:
			m.mu.Lock()
			ready := len(m.workers)
			planned := m.planned
			stats := append([]*workerStat(nil), m.stats...)
			m.mu.Unlock()
			fmt.Printf("STAGE|disp|ready=%d/%d\n", ready, planned)
			for i, st := range stats {
				fmt.Printf("STAGE|worker|%d|up=%d|down=%d\n", i, st.up.Load(), st.down.Load())
			}
		}
	}
}

func (m *multiChannel) Close() error {
	m.closeOnce.Do(func() {
		close(m.closed)
		if m.cancel != nil {
			m.cancel()
		}
		m.mu.Lock()
		ws := append([]Channel(nil), m.workers...)
		m.mu.Unlock()
		for _, w := range ws {
			_ = w.Close()
		}
	})
	return nil
}

func (t *turnChannel) Send(ctx context.Context, p []byte) error {
	if t.wrap == nil {
		return t.client.WriteTo(p, t.peer)
	}
	b, err := t.wrap.Wrap(p)
	if err != nil {
		return err
	}
	return t.client.WriteTo(b, t.peer)
}

func (t *turnChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		p, err := t.client.ReadPacket(ctx)
		if err != nil {
			return nil, err
		}
		if t.unwrap == nil {
			return p, nil
		}
		out, err := t.unwrap.Unwrap(p)
		if err != nil {
			if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
				continue
			}
			return nil, err
		}
		return out, nil
	}
}

func (t *turnChannel) Close() error {
	t.closeOnce.Do(func() {
		if t.done != nil {
			close(t.done)
		}
	})
	return t.client.Close()
}

// peerPort — порт пира: для сырого режима и direct берём rawPort, если задан
// (у qWDTT raw живёт на отдельном порту, по умолчанию 56003), иначе основной.
// PeerPort is exported for logging/diagnostics.
func PeerPort(p config.Profile) int {
	if p.Server.RawPort != 0 && (p.Mode == config.ModeRaw || p.Carrier == config.CarrierDirect) {
		return p.Server.RawPort
	}
	return p.Server.Port
}

func firstMode(s string) string {
	if s == "" {
		return obfs.ModeChacha
	}
	return s
}

func isAuthFailure(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "401") || strings.Contains(s, "unauthorized")
}
