package server

import (
	"bufio"
	"context"
	"encoding/binary"
	"errors"
	"io"
	"log"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/tunnel"
	"github.com/unitt/unitt/internal/wire"
	"github.com/unitt/unitt/internal/wrtc"
)

type UDPListener struct {
	conn    *net.UDPConn
	handler *tunnel.Server
	store   *Store
	compat  bool
	mu      sync.RWMutex
	peers   map[string]*peer
}

type inPkt struct {
	data  []byte
	plain bool
}

type peer struct {
	addr  *net.UDPAddr
	conn  *net.UDPConn
	in    chan inPkt
	read  *obfs.Session
	write *obfs.Session
	plain bool
	once  sync.Once
	done  chan struct{}
}

func ListenUDP(addr string, h *tunnel.Server, st *Store, compat bool) (*UDPListener, error) {
	ua, err := net.ResolveUDPAddr("udp", addr)
	if err != nil {
		return nil, err
	}
	c, err := net.ListenUDP("udp", ua)
	if err != nil {
		return nil, err
	}
	return &UDPListener{conn: c, handler: h, store: st, compat: compat, peers: make(map[string]*peer)}, nil
}

func (l *UDPListener) Run(ctx context.Context) error {
	buf := make([]byte, 65536)
	for {
		if err := l.conn.SetReadDeadline(time.Now().Add(time.Second)); err != nil {
			return err
		}
		n, addr, err := l.conn.ReadFromUDP(buf)
		if err != nil {
			if ne, ok := err.(net.Error); ok && ne.Timeout() {
				select {
				case <-ctx.Done():
					return nil
				default:
					continue
				}
			}
			return err
		}
		if n < 1 {
			continue
		}
		pkt := append([]byte(nil), buf[:n]...)
		key := addr.String()
		l.mu.RLock()
		p := l.peers[key]
		l.mu.RUnlock()
		if p != nil {
			select {
			case p.in <- inPkt{data: pkt, plain: p.plain}:
			default:
			}
			continue
		}
		plain, payload, read, serr := l.identify(pkt)
		if serr != nil {
			continue
		}
		p = &peer{
			addr: addr, conn: l.conn, in: make(chan inPkt, 256),
			read: read, plain: plain, done: make(chan struct{}),
		}
		if !plain {
			var w *obfs.Session
			if read != nil {
				// Reuse the same key material with a fresh SSRC and sequence space.
				cfg := read.Config()
				cfg.SSRC = 0
				// Сервер объявляет пару «голос + видео»: клиент переключится
				// только если умеет, старые клиенты остаются на 12 байтах.
				cfg.Announce = true
				w, _ = obfs.New(cfg)
			}
			p.write = w
			if w != nil && read != nil {
				w.AnnounceDual()
				read.Link(w)
			}
		}
		l.mu.Lock()
		l.peers[key] = p
		l.mu.Unlock()
		p.in <- inPkt{data: payload, plain: true}
		go func() {
			err := l.handler.Serve(ctx, p, key)
			if err != nil && !errors.Is(err, context.Canceled) {
				log.Printf("session %s: %v", key, err)
			}
			l.mu.Lock()
			delete(l.peers, key)
			l.mu.Unlock()
			p.Close()
		}()
	}
}

// identify returns plain=true for raw frames, or an obfs session.
func (l *UDPListener) identify(pkt []byte) (bool, []byte, *obfs.Session, error) {
	if len(pkt) >= wire.HeaderLen && pkt[0] == wire.Magic0 && pkt[1] == wire.Magic1 {
		return true, pkt, nil, nil
	}
	if isPlainHandshake(pkt) {
		return true, pkt, nil, nil
	}
	if !obfs.LooksLikeRTP(pkt, l.compat) {
		return false, nil, nil, errors.New("not rtp")
	}
	passwords := l.store.Passwords()
	srtp := pkt[0]&0x10 != 0
	for _, pw := range passwords {
		if srtp {
			key := obfs.DeriveSRTP(pw, obfs.SaltUnitt)
			s, err := obfs.New(obfs.Config{Key: obfs.DeriveKey(pw, obfs.SaltUnitt), SRTPKey: key, Mode: obfs.ModeSRTP, Compat: l.compat})
			if err == nil {
				if p, err := s.Unwrap(pkt); err == nil {
					return false, p, s, nil
				}
			}
			continue
		}
		for _, salt := range obfs.AllSalts {
			key := obfs.DeriveKey(pw, salt)
			s, err := obfs.New(obfs.Config{Key: key, Mode: obfs.ModeChacha, Compat: l.compat})
			if err != nil {
				continue
			}
			if p, err := s.Unwrap(pkt); err == nil {
				return false, p, s, nil
			}
		}
	}
	return false, nil, nil, errors.New("no matching key")
}

func isPlainHandshake(pkt []byte) bool {
	if len(pkt) == 0 {
		return false
	}
	if pkt[0] == 0xFF {
		return true
	}
	if len(pkt) > 64 {
		return false
	}
	msg := string(pkt)
	return strings.HasPrefix(msg, "GETCONF_RAW:") ||
		strings.HasPrefix(msg, "AUTH:") ||
		strings.HasPrefix(msg, "DISCONNECT_RAW:")
}

// uniqueSalts оставлена для совместимости конфигов: сервер теперь всегда
// перебирает все соли семейств (см. obfs.AllSalts).
func uniqueSalts(compat bool) []string {
	return obfs.AllSalts
}

func (p *peer) Send(ctx context.Context, b []byte) error {
	if p.plain {
		_, err := p.conn.WriteToUDP(b, p.addr)
		return err
	}
	if p.write == nil {
		return errors.New("peer: no write session")
	}
	out, err := p.write.Wrap(b)
	if err != nil {
		return err
	}
	_, err = p.conn.WriteToUDP(out, p.addr)
	return err
}

func (p *peer) Recv(ctx context.Context) ([]byte, error) {
	for {
		select {
		case item := <-p.in:
			if item.plain {
				return item.data, nil
			}
			if p.read == nil {
				return nil, errors.New("peer: no read session")
			}
			out, err := p.read.Unwrap(item.data)
			if err != nil {
				// Ignore stray/corrupt UDP packets instead of killing an active session.
				if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
					continue
				}
				return nil, err
			}
			return out, nil
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-p.done:
			return nil, errors.New("peer: closed")
		}
	}
}

func (p *peer) Close() error {
	p.once.Do(func() { close(p.done) })
	return nil
}

// TCPListener handles length-prefixed wire frames for carrier=direct transport=tcp.
type TCPListener struct {
	ln      net.Listener
	handler *tunnel.Server
}

func ListenTCP(addr string, h *tunnel.Server) (*TCPListener, error) {
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return nil, err
	}
	return &TCPListener{ln: ln, handler: h}, nil
}

func (t *TCPListener) Run(ctx context.Context) error {
	go func() {
		<-ctx.Done()
		_ = t.ln.Close()
	}()
	for {
		c, err := t.ln.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return nil
			}
			return err
		}
		go func() {
			// Первая строка решает: SDP: → WebRTC-хендшейк, иначе wire-поток.
			br := bufio.NewReader(c)
			_ = c.SetReadDeadline(time.Now().Add(30 * time.Second))
			line, err := br.ReadString('\n')
			_ = c.SetReadDeadline(time.Time{})
			if err != nil {
				_ = c.Close()
				return
			}
			if wrtc.IsOffer(line) {
				wch, err := wrtc.Accept(ctx, &bufferedConn{Reader: br, Conn: c, first: line})
				if err != nil {
					key := "wrtc:" + c.RemoteAddr().String()
					log.Printf("wrtc accept %s: %v", key, err)
					_ = c.Close()
					return
				}
				wkey := "wrtc:" + c.RemoteAddr().String()
				if err := t.handler.Serve(ctx, wch, wkey); err != nil && !errors.Is(err, context.Canceled) && !errors.Is(err, io.EOF) {
					log.Printf("wrtc session %s: %v", wkey, err)
				}
				_ = wch.Close()
				return
			}
			tp := &tcpPeer{conn: &bufferedConn{Reader: br, Conn: c, first: line}}
			key := "tcp:" + c.RemoteAddr().String()
			err = t.handler.Serve(ctx, tp, key)
			if err != nil && !errors.Is(err, context.Canceled) && !errors.Is(err, io.EOF) {
				log.Printf("tcp session %s: %v", key, err)
			}
			_ = tp.Close()
		}()
	}
}

type tcpPeer struct {
	conn    net.Conn
	writeMu sync.Mutex
}

// bufferedConn отдаёт сначала уже прочитанную первую строку, затем остальное.
type bufferedConn struct {
	net.Conn
	Reader *bufio.Reader
	first  string
	mu     sync.Mutex
}

func (b *bufferedConn) Read(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.first != "" {
		n := copy(p, b.first)
		b.first = b.first[n:]
		return n, nil
	}
	return b.Reader.Read(p)
}

func (p *tcpPeer) Send(_ context.Context, b []byte) error {
	if len(b) > 65535 {
		return errors.New("tcp: frame too large")
	}
	p.writeMu.Lock()
	defer p.writeMu.Unlock()
	var hdr [2]byte
	binary.BigEndian.PutUint16(hdr[:], uint16(len(b)))
	if _, err := p.conn.Write(hdr[:]); err != nil {
		return err
	}
	_, err := p.conn.Write(b)
	return err
}

func (p *tcpPeer) Recv(ctx context.Context) ([]byte, error) {
	if dl, ok := ctx.Deadline(); ok {
		_ = p.conn.SetReadDeadline(dl)
	} else {
		_ = p.conn.SetReadDeadline(time.Time{})
	}
	var hdr [2]byte
	if _, err := io.ReadFull(p.conn, hdr[:]); err != nil {
		return nil, err
	}
	n := int(binary.BigEndian.Uint16(hdr[:]))
	if n == 0 || n > 65535 {
		return nil, errors.New("tcp: bad frame length")
	}
	buf := make([]byte, n)
	if _, err := io.ReadFull(p.conn, buf); err != nil {
		return nil, err
	}
	return buf, nil
}

func (p *tcpPeer) Close() error { return p.conn.Close() }
