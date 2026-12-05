// Package wrtc implements a WebRTC DataChannel carrier (client + server).
//
// Pure Go (pion), no NDK. Signaling is a single SDP offer/answer exchange over
// TCP to the server's listen address: "SDP:<base64>\n". Media is ICE/UDP with
// host candidates — the same reachability as direct UDP. DTLS-SCTP gives a
// standard WebRTC-shaped encrypted flow.
//
// Android note: interface enumeration (NETLINK_ROUTE) is denied on some ROMs,
// so ICE uses a zero stdnet.Net plus 1:1-NAT host candidates derived from the
// signaling path instead of enumerated interfaces.
package wrtc

import (
	"bufio"
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"time"

	"github.com/pion/ice/v4"
	"github.com/pion/transport/v5"
	"github.com/pion/transport/v5/stdnet"
	"github.com/pion/webrtc/v4"
)

const (
	dcLabel     = "unitt"
	sdpPrefix   = "SDP:"
	maxSDPLen   = 1 << 20
	openTimeout = 25 * time.Second
)

// Channel is a carrier.Channel over one ordered reliable DataChannel.
type Channel struct {
	dc     *webrtc.DataChannel
	pc     *webrtc.PeerConnection
	in     chan []byte
	opened chan struct{}
	closed chan struct{}
	once   sync.Once
}

func newAPI(localIPs ...string) (*webrtc.API, error) {
	se := webrtc.SettingEngine{}
	// Нулевой Net + статический список адресов: без перечисления интерфейсов
	// (NETLINK_ROUTE denied на части прошивок). Адреса — loopback и исходящий
	// IP сигнального маршрута через getsockname (пакетов не отправляет).
	se.SetNet(&staticNet{Net: new(stdnet.Net), addrs: localIPs})
	// mDNS-кандидаты (.local) на мобильных сетях бесполезны и шумят.
	se.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	// Loopback-кандидаты нужны для тестов и локальных сетапов.
	se.SetIncludeLoopbackCandidate(true)
	return webrtc.NewAPI(webrtc.WithSettingEngine(se)), nil
}

// staticNet отдаёт ICE фиксированный набор адресов вместо перечисления
// интерфейсов через netlink.
type staticNet struct {
	*stdnet.Net
	addrs []string
}

func (n *staticNet) Interfaces() ([]*transport.Interface, error) {
	lo := transport.NewInterface(net.Interface{Index: 1, MTU: 65536, Name: "lo", Flags: net.FlagLoopback | net.FlagUp})
	lo.AddAddress(&net.IPNet{IP: net.ParseIP("127.0.0.1"), Mask: net.CIDRMask(8, 32)})
	out := []*transport.Interface{lo}
	seen := map[string]bool{"127.0.0.1": true, "::1": true}
	for i, a := range n.addrs {
		ip := net.ParseIP(strings.TrimSpace(a))
		if ip == nil || seen[ip.String()] {
			continue
		}
		seen[ip.String()] = true
		bits := 32
		if ip.To4() == nil {
			bits = 128
		}
		ifc := transport.NewInterface(net.Interface{Index: i + 2, MTU: 1500, Name: fmt.Sprintf("un%d", i), Flags: net.FlagUp | net.FlagMulticast})
		ifc.AddAddress(&net.IPNet{IP: ip, Mask: net.CIDRMask(bits, bits)})
		out = append(out, ifc)
	}
	return out, nil
}

// localOutboundIP возвращает локальный IP для маршрута к addr без отправки
// пакетов и без перечисления интерфейсов.
func localOutboundIP(addr *net.UDPAddr) string {
	c, err := net.DialUDP("udp", nil, addr)
	if err != nil {
		return ""
	}
	defer c.Close()
	if udp, ok := c.LocalAddr().(*net.UDPAddr); ok {
		return udp.IP.String()
	}
	return ""
}

func newChannel(dc *webrtc.DataChannel, pc *webrtc.PeerConnection) *Channel {
	c := &Channel{
		dc: dc, pc: pc,
		in:     make(chan []byte, 256),
		opened: make(chan struct{}),
		closed: make(chan struct{}),
	}
	dc.OnOpen(func() { close(c.opened) })
	dc.OnClose(func() { c.once.Do(func() { close(c.closed) }) })
	dc.OnMessage(func(msg webrtc.DataChannelMessage) {
		if len(msg.Data) == 0 {
			return
		}
		select {
		case c.in <- append([]byte(nil), msg.Data...):
		default:
		}
	})
	return c
}

func (c *Channel) waitOpen(ctx context.Context) error {
	select {
	case <-c.opened:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(openTimeout):
		return errors.New("wrtc: datachannel open timeout")
	}
}

// Send transmits one packet (tunnel frames are ≤64KB, SCTP handles them).
func (c *Channel) Send(ctx context.Context, p []byte) error {
	if len(p) > 65531 {
		return errors.New("wrtc: payload too large")
	}
	if ctx != nil {
		select {
		case <-c.closed:
			return errors.New("wrtc: closed")
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
	}
	return c.dc.Send(p)
}

// Recv returns the next packet.
func (c *Channel) Recv(ctx context.Context) ([]byte, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	select {
	case b := <-c.in:
		return b, nil
	case <-c.closed:
		return nil, errors.New("wrtc: closed")
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// Close terminates the PeerConnection.
func (c *Channel) Close() error {
	c.once.Do(func() { close(c.closed) })
	if c.pc != nil {
		_ = c.pc.Close()
	}
	return nil
}

func encodeSDP(desc webrtc.SessionDescription) string {
	return base64.StdEncoding.EncodeToString([]byte(desc.SDP))
}

func decodeSDP(sdpType webrtc.SDPType, b64 string) (webrtc.SessionDescription, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil {
		return webrtc.SessionDescription{}, err
	}
	if len(raw) == 0 || len(raw) > maxSDPLen {
		return webrtc.SessionDescription{}, errors.New("wrtc: bad sdp length")
	}
	return webrtc.SessionDescription{Type: sdpType, SDP: string(raw)}, nil
}

func offerLocal(ctx context.Context, pc *webrtc.PeerConnection) (webrtc.SessionDescription, error) {
	offer, err := pc.CreateOffer(nil)
	if err != nil {
		return webrtc.SessionDescription{}, err
	}
	gather := webrtc.GatheringCompletePromise(pc)
	if err := pc.SetLocalDescription(offer); err != nil {
		return webrtc.SessionDescription{}, err
	}
	select {
	case <-gather:
	case <-ctx.Done():
		return webrtc.SessionDescription{}, ctx.Err()
	case <-time.After(openTimeout):
		return webrtc.SessionDescription{}, errors.New("wrtc: ice gather timeout")
	}
	return *pc.LocalDescription(), nil
}

// Dial performs TCP signaling to signalAddr (host:port) and returns an open channel.
func Dial(ctx context.Context, signalAddr string, timeout time.Duration) (*Channel, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	if timeout <= 0 {
		timeout = 20 * time.Second
	}
	srvAddr, err := net.ResolveUDPAddr("udp", signalAddr)
	if err != nil {
		return nil, fmt.Errorf("wrtc resolve: %w", err)
	}
	api, err := newAPI(localOutboundIP(srvAddr))
	if err != nil {
		return nil, err
	}
	pc, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return nil, err
	}
	dc, err := pc.CreateDataChannel(dcLabel, nil)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	ch := newChannel(dc, pc)
	offer, err := offerLocal(ctx, pc)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	d := net.Dialer{Timeout: timeout}
	conn, err := d.DialContext(ctx, "tcp", signalAddr)
	if err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal: %w", err)
	}
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if _, err := fmt.Fprintf(conn, "%s%s\n", sdpPrefix, encodeSDP(offer)); err != nil {
		conn.Close()
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal write: %w", err)
	}
	br := bufio.NewReader(conn)
	line, err := br.ReadString('\n')
	conn.Close()
	if err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal read: %w", err)
	}
	if !strings.HasPrefix(line, sdpPrefix) {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc: unexpected signal reply: %q", clip(line, 60))
	}
	answer, err := decodeSDP(webrtc.SDPTypeAnswer, strings.TrimPrefix(line, sdpPrefix))
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	if err := pc.SetRemoteDescription(answer); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc answer: %w", err)
	}
	if err := ch.waitOpen(ctx); err != nil {
		_ = pc.Close()
		return nil, err
	}
	return ch, nil
}

// Accept serves one TCP signaling connection: reads the offer, answers it,
// and returns the open data channel. The conn is closed before return.
func Accept(ctx context.Context, conn net.Conn) (*Channel, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(openTimeout))
	br := bufio.NewReader(conn)
	line, err := br.ReadString('\n')
	if err != nil {
		return nil, fmt.Errorf("wrtc signal read: %w", err)
	}
	if !strings.HasPrefix(line, sdpPrefix) {
		return nil, fmt.Errorf("wrtc: not an sdp offer: %q", clip(line, 60))
	}
	offer, err := decodeSDP(webrtc.SDPTypeOffer, strings.TrimPrefix(line, sdpPrefix))
	if err != nil {
		return nil, err
	}
	var localIP string
	if host, _, err := net.SplitHostPort(conn.LocalAddr().String()); err == nil {
		localIP = host
	}
	api, err := newAPI(localIP)
	if err != nil {
		return nil, err
	}
	pc, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return nil, err
	}
	dcCh := make(chan *webrtc.DataChannel, 1)
	pc.OnDataChannel(func(dc *webrtc.DataChannel) {
		select {
		case dcCh <- dc:
		default:
		}
	})
	if err := pc.SetRemoteDescription(offer); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc offer: %w", err)
	}
	answer, err := pc.CreateAnswer(nil)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	gather := webrtc.GatheringCompletePromise(pc)
	if err := pc.SetLocalDescription(answer); err != nil {
		_ = pc.Close()
		return nil, err
	}
	select {
	case <-gather:
	case <-ctx.Done():
		_ = pc.Close()
		return nil, ctx.Err()
	case <-time.After(openTimeout):
		_ = pc.Close()
		return nil, errors.New("wrtc: ice gather timeout")
	}
	if _, err := fmt.Fprintf(conn, "%s%s\n", sdpPrefix, encodeSDP(*pc.LocalDescription())); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal write: %w", err)
	}
	select {
	case dc := <-dcCh:
		ch := newChannel(dc, pc)
		if err := ch.waitOpen(ctx); err != nil {
			_ = pc.Close()
			return nil, err
		}
		return ch, nil
	case <-ctx.Done():
		_ = pc.Close()
		return nil, ctx.Err()
	case <-time.After(openTimeout):
		_ = pc.Close()
		return nil, errors.New("wrtc: no datachannel")
	}
}

// IsOffer reports whether the first client line is a WebRTC signaling offer.
func IsOffer(line string) bool { return strings.HasPrefix(line, sdpPrefix) }

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
