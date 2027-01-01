package carrier

import (
	"context"
	"errors"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
)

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
func newObfsPair(p config.Profile) (*obfs.Session, *obfs.Session, error) {
	key := obfs.DeriveKey(p.Server.Password, obfs.SaltFor(p.WrapSalt))
	var srtp []byte
	if p.Obfs == obfs.ModeSRTP {
		srtp = obfs.DeriveSRTP(p.Server.Password, obfs.SaltFrameCraft)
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
	w.OfferExtension()
	r.Link(w)
	return w, r, nil
}
