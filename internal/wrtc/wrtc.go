package wrtc

import (
	"context"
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
	dcLabel     = "framecraft"
	sdpPrefix   = "SDP:"
	maxSDPLen   = 1 << 20
	openTimeout = 25 * time.Second
)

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
	se.SetNet(&staticNet{Net: new(stdnet.Net), addrs: localIPs})
	se.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	se.SetIncludeLoopbackCandidate(true)
	return webrtc.NewAPI(webrtc.WithSettingEngine(se)), nil
}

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

func (c *Channel) Close() error {
	c.once.Do(func() { close(c.closed) })
	if c.pc != nil {
		_ = c.pc.Close()
	}
	return nil
}
