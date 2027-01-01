package proxy

import (
	"bufio"
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"sync"
	"sync/atomic"
	"time"

	"golang.org/x/net/http2"
	"golang.org/x/net/http2/hpack"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// CONNECT-UDP (RFC 9298) over HTTP/2: Guardian proxy carries UDP in an
// extended CONNECT stream (RFC 8441), each packet a DATAGRAM capsule (RFC
// 9297) with context ID 0.
//
// This is a small HTTP/2 client of its own, on x/net's framer, for two
// reasons. Under Go 1.27 x/net's http2.Transport hands over to net/http,
// which refuses the :protocol pseudo-header. And UDP belongs on a connection
// of its own: there a bulk download through a TCP tunnel does not delay a
// call's packets, and a packet the connection cannot take now is dropped, as
// UDP may be, instead of waiting behind the others.

const (
	// udpH2Preface starts an HTTP/2 connection.
	udpH2Preface = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"

	// udpH2StreamWindow and udpH2ConnWindow are the receive windows offered.
	// Packets are consumed as they arrive (dropped when the client is slow),
	// so the windows only have to outrun the network.
	udpH2StreamWindow = 1 << 20
	udpH2ConnWindow   = 16 << 20
	// udpH2WindowStep is how much is consumed before the window is topped up.
	udpH2WindowStep = 256 << 10
	// udpH2MaxFrame is the largest frame this client takes.
	udpH2MaxFrame = 64 << 10

	// udpH2MaxCapsule bounds a capsule: a UDP packet and its context ID.
	udpH2MaxCapsule = 65535 + 16
	// udpH2MaxQueued bounds what waits to be written, in bytes: more would
	// only delay the packets behind it (a call's, or QUIC's own congestion
	// control), so packets beyond it are dropped.
	udpH2MaxQueued = 256 << 10
	// udpH2ReadQueue is how many received packets of a stream wait for the
	// client; more are dropped.
	udpH2ReadQueue = 256

	// udpH2DefaultStreams is the streams per connection when the server names
	// no limit.
	udpH2DefaultStreams = 100
)

// Vars so that tests can shorten them.
var (
	// udpH2PingEvery spaces the keepalive PINGs; a connection silent for
	// udpH2DeadAfter counts as dead (its flows reopen on their next packet).
	udpH2PingEvery = 5 * time.Second
	udpH2DeadAfter = 15 * time.Second
	// udpH2IdleClose closes a connection without streams: nothing is kept
	// open toward Mozilla when no program sends UDP.
	udpH2IdleClose = time.Minute
	// udpH2WriteTimeout bounds one write to the network.
	udpH2WriteTimeout = 15 * time.Second
	// udpH2OpenTimeout bounds waiting for the answer to a CONNECT-UDP.
	udpH2OpenTimeout = 15 * time.Second
)

var (
	errUDPConnClosed = errors.New("upstream UDP connection closed")
	// errUDPNoConnectProtocol is a server that does not offer extended CONNECT.
	errUDPNoConnectProtocol = errors.New("proxy does not offer extended CONNECT")
	errUDPStreamReset       = errors.New("proxy reset the UDP stream")
	errUDPStreamEnded       = errors.New("proxy ended the UDP stream")
)

// udpH2Conn is one HTTP/2 connection to Guardian proxy, carrying CONNECT-UDP
// streams. Only writeLoop writes to the connection (HPACK needs one order),
// and only readLoop reads from it.
type udpH2Conn struct {
	conn      net.Conn
	bw        *bufio.Writer
	fr        *http2.Framer
	authority string
	// uploading, when set, says that packets sent may be why nothing arrives
	// (watchedConn.uploading).
	uploading func() bool

	// Written only by writeLoop.
	henc    *hpack.Encoder
	hbuf    bytes.Buffer
	nextID  uint32
	maxSent uint32

	ctrl   chan func() error
	data   chan udpH2Packet
	done   chan struct{}
	failed sync.Once
	// lastRead is the UnixNano of the last frame read.
	lastRead atomic.Int64
	// connUnacked is read data the connection's window was not topped up
	// for; readLoop's alone.
	connUnacked uint32

	mu             sync.Mutex
	err            error
	streams        map[uint32]*udpH2Stream
	pendingOpens   int
	draining       bool
	idleSince      time.Time
	sendWindow     int64
	streamWindow   int64
	maxFrameSize   uint32
	maxStreams     uint32
	queued         int
	connectAllowed bool
}

// udpH2Packet is a capsule waiting for writeLoop.
type udpH2Packet struct {
	stream  *udpH2Stream
	capsule []byte
}

// dialUDPH2 connects to the proxy and waits for its SETTINGS, which must
// offer extended CONNECT.
func dialUDPH2(proxyURL *url.URL, timeout time.Duration) (*udpH2Conn, error) {
	proxyHost := proxyURL.Host
	if proxyURL.Port() == "" {
		proxyHost = proxyURL.Hostname() + ":443"
	}
	ctx := context.Background()
	if timeout > 0 {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, timeout)
		defer cancel()
	}
	conn, watched, err := dialUpstreamTLS(ctx, proxyURL, proxyHost)
	if err != nil {
		return nil, err
	}
	c, err := newUDPH2Conn(ctx, conn, proxyHost)
	if err != nil {
		_ = conn.Close()
		return nil, err
	}
	c.uploading = watched.uploading
	logx.Info("upstream UDP connection established proxy=%s", proxyHost)
	return c, nil
}

// newUDPH2Conn runs HTTP/2 on conn; authority names the proxy in requests.
func newUDPH2Conn(ctx context.Context, conn net.Conn, authority string) (*udpH2Conn, error) {
	bw := bufio.NewWriterSize(conn, 64<<10)
	c := &udpH2Conn{
		conn:         conn,
		bw:           bw,
		fr:           http2.NewFramer(bw, conn),
		authority:    authority,
		nextID:       1,
		ctrl:         make(chan func() error, 256),
		data:         make(chan udpH2Packet, 4096),
		done:         make(chan struct{}),
		streams:      map[uint32]*udpH2Stream{},
		idleSince:    time.Now(),
		sendWindow:   65535,
		streamWindow: 65535,
		maxFrameSize: 16384,
		maxStreams:   udpH2DefaultStreams,
	}
	c.henc = hpack.NewEncoder(&c.hbuf)
	c.fr.ReadMetaHeaders = hpack.NewDecoder(4096, nil)
	c.fr.MaxHeaderListSize = 64 << 10
	c.fr.SetMaxReadFrameSize(udpH2MaxFrame)
	c.lastRead.Store(time.Now().UnixNano())

	deadline, ok := ctx.Deadline()
	if ok {
		_ = conn.SetDeadline(deadline)
	} else {
		_ = conn.SetDeadline(time.Now().Add(udpH2OpenTimeout))
	}
	if _, err := io.WriteString(bw, udpH2Preface); err != nil {
		return nil, err
	}
	if err := c.fr.WriteSettings(
		http2.Setting{ID: http2.SettingEnablePush, Val: 0},
		http2.Setting{ID: http2.SettingInitialWindowSize, Val: udpH2StreamWindow},
		http2.Setting{ID: http2.SettingMaxFrameSize, Val: udpH2MaxFrame},
	); err != nil {
		return nil, err
	}
	if err := c.fr.WriteWindowUpdate(0, udpH2ConnWindow-65535); err != nil {
		return nil, err
	}
	if err := bw.Flush(); err != nil {
		return nil, err
	}
	// The server's first frame is its SETTINGS (RFC 9113 3.4).
	first, err := c.fr.ReadFrame()
	if err != nil {
		return nil, fmt.Errorf("reading the proxy's settings: %w", err)
	}
	settings, ok := first.(*http2.SettingsFrame)
	if !ok || settings.IsAck() {
		return nil, fmt.Errorf("the proxy started with a %s frame", first.Header().Type)
	}
	if err := c.applySettings(settings); err != nil {
		return nil, err
	}
	if !c.connectAllowed {
		return nil, errUDPNoConnectProtocol
	}
	if err := c.fr.WriteSettingsAck(); err != nil {
		return nil, err
	}
	if err := bw.Flush(); err != nil {
		return nil, err
	}
	_ = conn.SetDeadline(time.Time{})
	go c.readLoop()
	go c.writeLoop()
	go c.keepAlive()
	return c, nil
}
