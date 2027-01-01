package proxy

import (
	"context"
	"fmt"
	"time"

	"golang.org/x/net/http2"
)

// readLoop handles what the server sends until the connection ends.
func (c *udpH2Conn) readLoop() {
	for {
		frame, err := c.fr.ReadFrame()
		if err != nil {
			c.fail(fmt.Errorf("%w: %w", errUDPConnClosed, err))
			return
		}
		c.lastRead.Store(time.Now().UnixNano())
		switch f := frame.(type) {
		case *http2.SettingsFrame:
			if f.IsAck() {
				continue
			}
			if err := c.applySettings(f); err != nil {
				c.fail(err)
				return
			}
			c.control(c.fr.WriteSettingsAck)
		case *http2.MetaHeadersFrame:
			if s := c.stream(f.StreamID); s != nil {
				s.gotHeaders(f)
			}
		case *http2.DataFrame:
			c.gotData(f)
		case *http2.WindowUpdateFrame:
			c.gotWindowUpdate(f)
		case *http2.PingFrame:
			if !f.IsAck() {
				data := f.Data
				c.control(func() error { return c.fr.WritePing(true, data) })
			}
		case *http2.RSTStreamFrame:
			if s := c.stream(f.StreamID); s != nil {
				s.stopped.Store(true)
				c.endStream(s, fmt.Errorf("%w: %s", errUDPStreamReset, f.ErrCode))
			}
		case *http2.GoAwayFrame:
			c.gotGoAway(f)
		}
	}
}

func (c *udpH2Conn) stream(id uint32) *udpH2Stream {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.streams[id]
}

// endStream ends s with err and removes it, resetting it toward the server
// unless the server reset it. A stream whose request was not written yet has no
// ID: writeHeaders then sees it ended and writes nothing.
func (c *udpH2Conn) endStream(s *udpH2Stream, err error) {
	s.finish(err)
	c.mu.Lock()
	id := s.id.Load()
	if id != 0 && c.streams[id] == s {
		delete(c.streams, id)
		if len(c.streams) == 0 {
			c.idleSince = time.Now()
		}
	}
	c.mu.Unlock()
	if id == 0 {
		return
	}
	c.control(func() error {
		if s.stopped.Swap(true) {
			return nil
		}
		return c.fr.WriteRSTStream(id, http2.ErrCodeCancel)
	})
}

// gotData gives a DATA frame's capsules to its stream and tops up the
// windows. A frame for a stream that ended still counts against the
// connection's window.
func (c *udpH2Conn) gotData(f *http2.DataFrame) {
	length := f.Length
	c.connUnacked += length
	if c.connUnacked >= udpH2WindowStep {
		n := c.connUnacked
		c.connUnacked = 0
		c.control(func() error { return c.fr.WriteWindowUpdate(0, n) })
	}
	s := c.stream(f.StreamID)
	if s == nil {
		return
	}
	if err := s.gotCapsuleData(f.Data()); err != nil {
		c.endStream(s, err)
		return
	}
	s.unacked += length
	if s.unacked >= udpH2WindowStep {
		n := s.unacked
		s.unacked = 0
		id := s.id.Load()
		c.control(func() error {
			if s.stopped.Load() {
				return nil
			}
			return c.fr.WriteWindowUpdate(id, n)
		})
	}
	if f.StreamEnded() {
		c.endStream(s, errUDPStreamEnded)
	}
}

func (c *udpH2Conn) gotWindowUpdate(f *http2.WindowUpdateFrame) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if f.StreamID == 0 {
		c.sendWindow += int64(f.Increment)
		return
	}
	if s := c.streams[f.StreamID]; s != nil {
		s.sendWindow += int64(f.Increment)
	}
}

// gotGoAway stops new streams, and ends the ones the server will not serve.
func (c *udpH2Conn) gotGoAway(f *http2.GoAwayFrame) {
	var gone []*udpH2Stream
	c.mu.Lock()
	c.draining = true
	for id, s := range c.streams {
		if id > f.LastStreamID {
			gone = append(gone, s)
		}
	}
	c.mu.Unlock()
	for _, s := range gone {
		c.endStream(s, fmt.Errorf("%w: %s", errUDPConnClosed, f.ErrCode))
	}
}

// open asks the proxy for a stream to host:port and waits for the answer.
func (c *udpH2Conn) open(ctx context.Context, token, host, port string) (*udpH2Stream, error) {
	c.mu.Lock()
	if c.err != nil {
		err := c.err
		c.mu.Unlock()
		return nil, err
	}
	if c.draining {
		c.mu.Unlock()
		return nil, errUDPConnClosed
	}
	c.pendingOpens++
	c.mu.Unlock()
	s := &udpH2Stream{
		c:      c,
		opened: make(chan error, 1),
		in:     make(chan []byte, udpH2ReadQueue),
		done:   make(chan struct{}),
	}
	if !c.control(func() error { return c.writeHeaders(s, token, host, port) }) {
		return nil, errUDPConnClosed
	}
	select {
	case err := <-s.opened:
		if err != nil {
			c.endStream(s, err)
			return nil, err
		}
		return s, nil
	case <-c.done:
		return nil, errUDPConnClosed
	case <-ctx.Done():
		c.endStream(s, ctx.Err())
		return nil, &tunnelOpenTimeoutError{timeout: udpH2OpenTimeout}
	}
}
