package server

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
	"github.com/unitt/unitt/internal/tunnel"
)

// S3Listener discovers sessions by their meta.json object and serves each
// session prefix as a carrier channel.
type S3Listener struct {
	Cfg     config.S3Config
	Handler *tunnel.Server
	Prefix  string
	PW      func() []string

	mu    sync.Mutex
	known map[string]bool
}

func NewS3Listener(cfg config.S3Config, h *tunnel.Server, pw func() []string) *S3Listener {
	prefix := strings.Trim(cfg.Prefix, "/")
	if prefix == "" {
		prefix = "unitt"
	}
	if pw == nil {
		pw = func() []string { return nil }
	}
	return &S3Listener{Cfg: cfg, Handler: h, Prefix: prefix, PW: pw, known: make(map[string]bool)}
}

func (s *S3Listener) Run(ctx context.Context) error {
	c, err := carrier.NewS3Client(s.Cfg)
	if err != nil {
		return err
	}
	for {
		select {
		case <-ctx.Done():
			return nil
		case <-time.After(500 * time.Millisecond):
		}
		keys, err := c.List(ctx, s.Prefix+"/")
		if err != nil {
			continue
		}
		for _, k := range keys {
			if !strings.HasSuffix(k, "/meta.json") {
				continue
			}
			sid := strings.TrimSuffix(strings.TrimPrefix(k, s.Prefix+"/"), "/meta.json")
			if sid == "" {
				continue
			}
			s.mu.Lock()
			if s.known[sid] {
				s.mu.Unlock()
				continue
			}
			s.known[sid] = true
			s.mu.Unlock()
			ch := &s3ServerChannel{c: c, base: s.Prefix + "/" + sid, sid: sid, done: make(chan struct{}), pw: s.PW}
			go func() {
				_ = s.Handler.Serve(ctx, ch, "s3:"+sid)
				ch.cleanup()
				s.mu.Lock()
				delete(s.known, sid)
				s.mu.Unlock()
			}()
		}
	}
}

type s3ServerChannel struct {
	c    *carrier.S3Client
	base string
	sid  string
	seq  uint32
	pw   func() []string
	mu   sync.Mutex
	read *obfs.Session
	write *obfs.Session
	wkey []byte
	done chan struct{}
	once sync.Once
}

func (s *s3ServerChannel) Send(ctx context.Context, p []byte) error {
	s.mu.Lock()
	n := s.seq
	s.seq++
	wr := s.write
	s.mu.Unlock()
	if wr == nil {
		return errors.New("s3: no session key yet (client must send AUTH first)")
	}
	b, err := wr.Wrap(p)
	if err != nil {
		return err
	}
	return s.c.Put(ctx, fmt.Sprintf("%s/s2c/%010d.bin", s.base, n), b)
}

func (s *s3ServerChannel) Recv(ctx context.Context) ([]byte, error) {
	for {
		keys, err := s.c.List(ctx, s.base+"/c2s/")
		if err != nil {
			return nil, err
		}
		if len(keys) > 0 {
			b, err := s.c.Get(ctx, keys[0])
			if err != nil {
				return nil, err
			}
			_ = s.c.Delete(context.Background(), keys[0])
			out, err := s.unwrap(b)
			if err != nil {
				continue
			}
			return out, nil
		}
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-s.done:
			return nil, errors.New("s3: closed")
		case <-time.After(150 * time.Millisecond):
		}
	}
}

// unwrap подбирает пароль как UDP-identify: первый успешный Unwrap фиксирует
// read/write сессии.
func (s *s3ServerChannel) unwrap(b []byte) ([]byte, error) {
	s.mu.Lock()
	rd := s.read
	s.mu.Unlock()
	if rd != nil {
		return rd.Unwrap(b)
	}
	for _, pw := range s.pw() {
		for _, salt := range []string{obfs.SaltUnitt, obfs.SaltWDTT} {
			key := obfs.DeriveKey(pw, salt)
			r, err := obfs.New(obfs.Config{Key: key, Mode: obfs.ModeChacha})
			if err != nil {
				continue
			}
			out, err := r.Unwrap(b)
			if err != nil {
				continue
			}
			w, err := obfs.New(obfs.Config{Key: key, Mode: obfs.ModeChacha})
			if err != nil {
				continue
			}
			s.mu.Lock()
			s.read = r
			s.write = w
			s.wkey = key
			s.mu.Unlock()
			return out, nil
		}
	}
	return nil, obfs.ErrAuth
}

func (s *s3ServerChannel) Close() error {
	s.once.Do(func() {
		if s.done != nil {
			close(s.done)
		}
	})
	s.cleanup()
	return nil
}

func (s *s3ServerChannel) cleanup() {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if keys, err := s.c.List(ctx, s.base+"/"); err == nil {
		for _, k := range keys {
			_ = s.c.Delete(ctx, k)
		}
	}
}
