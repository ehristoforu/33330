package proxy

import (
	"fmt"
	"net"
	"net/http"
	"strconv"
	"sync"
	"sync/atomic"

	"golang.org/x/net/http2"
)

// udpH2Stream is one CONNECT-UDP stream: packets to one destination and its
// replies.
type udpH2Stream struct {
	c *udpH2Conn
	// id is 0 until writeLoop writes the request.
	id atomic.Uint32
	// sendWindow is guarded by c.mu.
	sendWindow int64
	// stopped: no more frames for this stream.
	stopped atomic.Bool
	// capsules holds a capsule still incomplete, unacked what the window was
	// not topped up for; readLoop's alone.
	capsules []byte
	unacked  uint32

	opened chan error
	in     chan []byte
	done   chan struct{}
	once   sync.Once
	err    error
	// traffic, when set, counts the packets' bytes.
	traffic func(int)
}

func (s *udpH2Stream) isDone() bool {
	select {
	case <-s.done:
		return true
	default:
		return false
	}
}

// finish ends the stream with err; a wait for the answer ends too.
func (s *udpH2Stream) finish(err error) {
	s.once.Do(func() {
		s.err = err
		close(s.done)
		select {
		case s.opened <- err:
		default:
		}
	})
}

// gotHeaders is the answer to the request (a later block is ignored).
func (s *udpH2Stream) gotHeaders(f *http2.MetaHeadersFrame) {
	status, err := strconv.Atoi(f.PseudoValue("status"))
	if err != nil {
		s.c.endStream(s, fmt.Errorf("the proxy's answer has no status: %w", err))
		return
	}
	switch {
	case status >= 200 && status < 300:
		select {
		case s.opened <- nil:
		default:
		}
	case status >= 100 && status < 200:
	default:
		e := &proxyConnectHTTPError{statusCode: status, status: strconv.Itoa(status) + " " + http.StatusText(status)}
		for _, field := range f.RegularFields() {
			if field.Name == "proxy-status" {
				e.body = field.Value
			}
		}
		s.c.endStream(s, e)
		return
	}
	if f.StreamEnded() {
		s.c.endStream(s, errUDPStreamEnded)
	}
}

// gotCapsuleData takes the bytes of a DATA frame: whole DATAGRAM capsules go
// to the reader, the rest waits for the next frame. Other capsule types are
// skipped, as RFC 9297 asks; a capsule too large to be a packet is an error.
func (s *udpH2Stream) gotCapsuleData(data []byte) error {
	buf := data
	if len(s.capsules) > 0 {
		s.capsules = append(s.capsules, data...)
		buf = s.capsules
	}
	for {
		kind, n1 := quicVarint(buf)
		if n1 == 0 {
			break
		}
		size, n2 := quicVarint(buf[n1:])
		if n2 == 0 {
			break
		}
		if size > udpH2MaxCapsule {
			return fmt.Errorf("a capsule of %d bytes from the proxy", size)
		}
		end := n1 + n2 + int(size)
		if end > len(buf) {
			break
		}
		if kind == 0 {
			s.gotDatagram(buf[n1+n2 : end])
		}
		buf = buf[end:]
	}
	// What is left waits; copied, as the framer reuses its buffer.
	s.capsules = append(s.capsules[:0], buf...)
	return nil
}

// gotDatagram queues a packet for the reader, or drops it when the reader is
// behind.
func (s *udpH2Stream) gotDatagram(payload []byte) {
	id, n := quicVarint(payload)
	if n == 0 || id != 0 {
		return
	}
	packet := append([]byte(nil), payload[n:]...)
	select {
	case s.in <- packet:
	default:
	}
}

// ReadPacket returns the next packet from the destination.
func (s *udpH2Stream) ReadPacket(p []byte) (int, error) {
	select {
	case packet := <-s.in:
		return s.deliver(p, packet), nil
	default:
	}
	select {
	case packet := <-s.in:
		return s.deliver(p, packet), nil
	case <-s.done:
		return 0, s.err
	}
}

func (s *udpH2Stream) deliver(p, packet []byte) int {
	n := copy(p, packet)
	if s.traffic != nil {
		s.traffic(n)
	}
	return n
}

// WritePacket sends p to the destination. It does not wait: a packet the
// connection cannot take now (its flow-control window or its queue is full)
// is dropped, like a packet a full router drops. The error is only for a
// stream that ended.
func (s *udpH2Stream) WritePacket(p []byte) error {
	if s.isDone() {
		return s.err
	}
	capsule := appendQUICVarint(make([]byte, 0, len(p)+8), 0)
	capsule = appendQUICVarint(capsule, uint64(len(p)+1))
	capsule = append(capsule, 0)
	capsule = append(capsule, p...)

	c := s.c
	c.mu.Lock()
	size := len(capsule)
	if c.err != nil || c.queued+size > udpH2MaxQueued || c.sendWindow < int64(size) || s.sendWindow < int64(size) {
		c.mu.Unlock()
		return nil
	}
	select {
	case c.data <- udpH2Packet{stream: s, capsule: capsule}:
		c.queued += size
		c.sendWindow -= int64(size)
		s.sendWindow -= int64(size)
	default:
	}
	c.mu.Unlock()
	if s.traffic != nil {
		s.traffic(len(p))
	}
	return nil
}

// Close ends the stream.
func (s *udpH2Stream) Close() error {
	s.c.endStream(s, net.ErrClosed)
	return nil
}

// quicVarint reads a QUIC variable-length integer (RFC 9000 16) from b, and
// how many bytes it took; 0 when b is too short.
func quicVarint(b []byte) (uint64, int) {
	if len(b) == 0 {
		return 0, 0
	}
	length := 1 << (b[0] >> 6)
	if len(b) < length {
		return 0, 0
	}
	v := uint64(b[0] & 0x3f)
	for _, next := range b[1:length] {
		v = v<<8 | uint64(next)
	}
	return v, length
}

// appendQUICVarint appends v as a QUIC variable-length integer.
func appendQUICVarint(b []byte, v uint64) []byte {
	switch {
	case v < 1<<6:
		return append(b, byte(v))
	case v < 1<<14:
		return append(b, byte(v>>8)|0x40, byte(v))
	case v < 1<<30:
		return append(b, byte(v>>24)|0x80, byte(v>>16), byte(v>>8), byte(v))
	}
	return append(b, byte(v>>56)|0xc0, byte(v>>48), byte(v>>40), byte(v>>32), byte(v>>24), byte(v>>16), byte(v>>8), byte(v))
}

// connectUDPPath is the path of a CONNECT-UDP request to host:port (RFC 9298
// 2.1, the default template): an IPv6 address has its colons encoded.
func connectUDPPath(host, port string) string {
	return "/.well-known/masque/udp/" + pathSegment(host) + "/" + pathSegment(port) + "/"
}

// pathSegment percent-encodes all but RFC 3986's unreserved characters.
func pathSegment(s string) string {
	const hex = "0123456789ABCDEF"
	var b []byte
	for i := 0; i < len(s); i++ {
		c := s[i]
		switch {
		case 'a' <= c && c <= 'z', 'A' <= c && c <= 'Z', '0' <= c && c <= '9', c == '-', c == '.', c == '_', c == '~':
			b = append(b, c)
		default:
			b = append(b, '%', hex[c>>4], hex[c&15])
		}
	}
	return string(b)
}
