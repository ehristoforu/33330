package proxy

import (
	"fmt"
	"net/http"
	"time"

	"golang.org/x/net/http2"
	"golang.org/x/net/http2/hpack"

	"github.com/framecraft/framecraft/internal/mozilla/controlplane"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// applySettings takes the server's settings.
func (c *udpH2Conn) applySettings(f *http2.SettingsFrame) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	return f.ForeachSetting(func(s http2.Setting) error {
		switch s.ID {
		case http2.SettingEnableConnectProtocol:
			c.connectAllowed = s.Val == 1
		case http2.SettingMaxConcurrentStreams:
			c.maxStreams = s.Val
		case http2.SettingMaxFrameSize:
			c.maxFrameSize = s.Val
		case http2.SettingInitialWindowSize:
			delta := int64(s.Val) - c.streamWindow
			c.streamWindow = int64(s.Val)
			for _, stream := range c.streams {
				stream.sendWindow += delta
			}
		case http2.SettingHeaderTableSize:
			size := s.Val
			// The encoder is writeLoop's, which runs once this returns.
			go c.control(func() error {
				c.henc.SetMaxDynamicTableSize(size)
				return nil
			})
		}
		return nil
	})
}

// control runs fn in writeLoop; false when the connection ended.
func (c *udpH2Conn) control(fn func() error) bool {
	select {
	case c.ctrl <- fn:
		return true
	case <-c.done:
		return false
	}
}

// fail ends the connection and every stream with err.
func (c *udpH2Conn) fail(err error) {
	c.failed.Do(func() {
		c.mu.Lock()
		c.err = err
		streams := make([]*udpH2Stream, 0, len(c.streams))
		for _, s := range c.streams {
			streams = append(streams, s)
		}
		c.streams = map[uint32]*udpH2Stream{}
		c.mu.Unlock()
		close(c.done)
		_ = c.conn.Close()
		for _, s := range streams {
			s.finish(err)
		}
	})
}

// usable reports whether the connection is alive and takes new streams.
func (c *udpH2Conn) usable() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.err == nil && !c.draining && uint32(len(c.streams)+c.pendingOpens) < c.maxStreams
}

// ended reports whether the connection is gone.
func (c *udpH2Conn) ended() bool {
	select {
	case <-c.done:
		return true
	default:
		return false
	}
}

// keepAlive PINGs the server so that a connection the network stopped
// carrying is found, and closes the connection when nothing uses it.
func (c *udpH2Conn) keepAlive() {
	ticker := time.NewTicker(udpH2PingEvery)
	defer ticker.Stop()
	for {
		select {
		case <-c.done:
			return
		case <-ticker.C:
		}
		if since := time.Since(time.Unix(0, c.lastRead.Load())); since > udpH2DeadAfter && (c.uploading == nil || !c.uploading()) {
			logx.Debug("upstream UDP connection silent; closing it proxy=%s silent=%s", c.authority, since.Round(time.Second))
			c.fail(errUDPConnClosed)
			return
		}
		c.mu.Lock()
		idle := len(c.streams) == 0 && c.pendingOpens == 0
		quiet := time.Since(c.idleSince)
		draining := c.draining
		c.mu.Unlock()
		if idle && (draining || quiet > udpH2IdleClose) {
			logx.Debug("upstream UDP connection unused; closing it proxy=%s", c.authority)
			c.fail(errUDPConnClosed)
			return
		}
		c.control(func() error { return c.fr.WritePing(false, [8]byte{'u', 'd', 'p'}) })
	}
}

// writeLoop writes what control and writePacket queue, control frames
// first, flushing when nothing more waits.
func (c *udpH2Conn) writeLoop() {
	for {
		var err error
		select {
		case <-c.done:
			return
		case fn := <-c.ctrl:
			_ = c.conn.SetWriteDeadline(time.Now().Add(udpH2WriteTimeout))
			err = fn()
		case p := <-c.data:
			_ = c.conn.SetWriteDeadline(time.Now().Add(udpH2WriteTimeout))
			err = c.writeCapsule(p)
		}
		for more := true; more && err == nil; {
			select {
			case fn := <-c.ctrl:
				err = fn()
			default:
				select {
				case fn := <-c.ctrl:
					err = fn()
				case p := <-c.data:
					err = c.writeCapsule(p)
				default:
					more = false
				}
			}
		}
		if err == nil {
			err = c.bw.Flush()
		}
		if err != nil {
			c.fail(fmt.Errorf("%w: %w", errUDPConnClosed, err))
			return
		}
	}
}

// writeCapsule writes a queued packet as DATA frames, unless its stream ended
// meanwhile.
func (c *udpH2Conn) writeCapsule(p udpH2Packet) error {
	c.mu.Lock()
	c.queued -= len(p.capsule)
	maxFrame := int(c.maxFrameSize)
	c.mu.Unlock()
	if p.stream.stopped.Load() || p.stream.isDone() {
		return nil
	}
	id := p.stream.id.Load()
	for capsule := p.capsule; len(capsule) > 0; {
		n := min(len(capsule), maxFrame)
		if err := c.fr.WriteData(id, false, capsule[:n]); err != nil {
			return err
		}
		capsule = capsule[n:]
	}
	return nil
}

// writeHeaders starts a stream with its CONNECT-UDP request.
func (c *udpH2Conn) writeHeaders(s *udpH2Stream, token, host, port string) error {
	if s.isDone() {
		c.mu.Lock()
		c.pendingOpens--
		c.mu.Unlock()
		return nil
	}
	c.hbuf.Reset()
	enc := func(name, value string, sensitive bool) {
		_ = c.henc.WriteField(hpack.HeaderField{Name: name, Value: value, Sensitive: sensitive})
	}
	enc(":method", http.MethodConnect, false)
	enc(":protocol", "connect-udp", false)
	enc(":scheme", "https", false)
	enc(":authority", c.authority, false)
	enc(":path", connectUDPPath(host, port), false)
	enc("capsule-protocol", "?1", false)
	enc("proxy-authorization", "Bearer "+token, true)
	// As Firefox's CONNECT.
	enc("user-agent", controlplane.FirefoxUserAgent(), false)
	id := c.nextID
	c.nextID += 2
	c.mu.Lock()
	if c.nextID > 1<<30 {
		c.draining = true
	}
	c.pendingOpens--
	s.id.Store(id)
	c.streams[id] = s
	s.sendWindow = c.streamWindow
	c.mu.Unlock()
	return c.fr.WriteHeaders(http2.HeadersFrameParam{
		StreamID:      id,
		BlockFragment: c.hbuf.Bytes(),
		EndHeaders:    true,
	})
}
