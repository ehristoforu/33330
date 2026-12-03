package server

import (
	"context"
	"errors"
	"log"
	"net"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/tunnel"
	"github.com/unitt/unitt/internal/wire"
)

type UDPListener struct {
	conn    *net.UDPConn
	handler *tunnel.Server
	store   *Store
	compat  bool
	mu      sync.RWMutex
	peers   map[string]*peer
}

type peer struct {
	addr  *net.UDPAddr
	conn  *net.UDPConn
	in    chan []byte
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
			case p.in <- pkt:
			default:
			}
			continue
		}
		plain, payload, read, serr := l.identify(pkt)
		if serr != nil {
			continue
		}
		p = &peer{
			addr: addr, conn: l.conn, in: make(chan []byte, 256),
			read: read, plain: plain, done: make(chan struct{}),
		}
		if !plain {
			var w *obfs.Session
			if read != nil {
				// Reuse the same key material; a separate session gets its own
				// SSRC and sequence space.
				cfg := read.Config()
				w, _ = obfs.New(cfg)
			}
			p.write = w
		}
		l.mu.Lock()
		l.peers[key] = p
		l.mu.Unlock()
		p.in <- payload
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
		for _, salt := range uniqueSalts(l.compat) {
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

func uniqueSalts(compat bool) []string {
	if compat {
		return []string{obfs.SaltUnitt, obfs.SaltWDTT}
	}
	return []string{obfs.SaltUnitt}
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
	select {
	case b := <-p.in:
		if p.plain {
			return b, nil
		}
		if p.read == nil {
			return nil, errors.New("peer: no read session")
		}
		return p.read.Unwrap(b)
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-p.done:
		return nil, errors.New("peer: closed")
	}
}

func (p *peer) Close() error {
	p.once.Do(func() { close(p.done) })
	return nil
}
