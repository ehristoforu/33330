package awgmode

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"sync/atomic"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

type WarpDialer struct {
	cfg       Config
	dev       *device.Device
	ep        *channel.Endpoint
	stack     *stack.Stack
	tun       *memTun
	ctx       context.Context
	cancel    context.CancelFunc
	closeOnce sync.Once
	closed    atomic.Bool
	ready     atomic.Bool
	hasV6     bool
	logf      func(string, ...any)
}

func StartDialer(parent context.Context, cfg Config, logf func(string, ...any)) (*WarpDialer, error) {
	cfg.applyDefaults()
	if err := cfg.Validate(); err != nil {
		return nil, err
	}
	raw, err := cfg.ToUAPI()
	if err != nil {
		return nil, err
	}
	mtu := cfg.MTU
	if mtu < 1280 {
		mtu = 1280
	}
	if mtu > 1420 {
		mtu = 1420
	}
	opts := stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	}
	s := stack.New(opts)
	ep := channel.New(2048, uint32(mtu), "")
	if err := s.CreateNIC(1, ep); err != nil {
		s.Close()
		ep.Close()
		return nil, fmt.Errorf("awg dialer: create nic: %v", err)
	}
	v4, err := parseDialerAddr(cfg.AddressV4, false)
	if err != nil {
		s.Close()
		ep.Close()
		return nil, fmt.Errorf("awg dialer: addressV4: %w", err)
	}
	if err := s.AddProtocolAddress(1, tcpip.ProtocolAddress{
		Protocol:          ipv4.ProtocolNumber,
		AddressWithPrefix: tcpip.AddrFrom4(v4.As4()).WithPrefix(),
	}, stack.AddressProperties{}); err != nil {
		s.Close()
		ep.Close()
		return nil, fmt.Errorf("awg dialer: add ipv4: %v", err)
	}
	hasV6 := false
	if v6raw := cfg.AddressV6; v6raw != "" {
		if v6, verr := parseDialerAddr(v6raw, true); verr == nil {
			if aerr := s.AddProtocolAddress(1, tcpip.ProtocolAddress{
				Protocol:          ipv6.ProtocolNumber,
				AddressWithPrefix: tcpip.AddrFrom16(v6.As16()).WithPrefix(),
			}, stack.AddressProperties{}); aerr == nil {
				hasV6 = true
			}
		}
	}
	s.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: 1},
		{Destination: header.IPv6EmptySubnet, NIC: 1},
	})
	ctx, cancel := context.WithCancel(parent)
	mt := newMemTun(ctx, ep, mtu)
	bind := newReservedBind(cfg)
	dev := device.NewDevice(mt, bind, device.NewLogger(device.LogLevelError, ""))
	if err := dev.IpcSet(raw); err != nil {
		cancel()
		_ = mt.Close()
		s.Close()
		ep.Close()
		return nil, fmt.Errorf("awg dialer: ipcset: %w", err)
	}
	if err := dev.Up(); err != nil {
		cancel()
		_ = mt.Close()
		s.Close()
		ep.Close()
		return nil, fmt.Errorf("awg dialer: up: %w", err)
	}
	if logf != nil {
		logf("WARP split: туннель запущен · %s", cfg.Endpoint)
	}
	done := make(chan struct{})
	d := &WarpDialer{cfg: cfg, dev: dev, ep: ep, stack: s, tun: mt, ctx: ctx, cancel: cancel, hasV6: hasV6, logf: logf}
	go endpointLoop(done, dev, cfg, bind, logf, nil)
	go dialerHandshakeLog(done, dev, cfg, d)
	go func() {
		<-ctx.Done()
		close(done)
	}()
	return d, nil
}

func parseDialerAddr(raw string, wantV6 bool) (netip.Addr, error) {
	s := raw
	for i := 0; i < len(s); i++ {
		if s[i] == '/' {
			s = s[:i]
			break
		}
	}
	addr, err := netip.ParseAddr(s)
	if err != nil {
		return netip.Addr{}, err
	}
	addr = addr.Unmap()
	if wantV6 {
		if !addr.Is6() {
			return netip.Addr{}, fmt.Errorf("ipv6 expected")
		}
		return addr, nil
	}
	if !addr.Is4() {
		return netip.Addr{}, fmt.Errorf("ipv4 expected")
	}
	return addr, nil
}

func dialerHandshakeLog(done <-chan struct{}, dev *device.Device, cfg Config, d *WarpDialer) {
	started := time.Now()
	reportedUp := false
	reportedSlow := false
	ticker := time.NewTicker(time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-done:
			return
		case <-ticker.C:
		}
		raw, err := dev.IpcGet()
		if err != nil {
			continue
		}
		if handshakeSeen(raw) {
			d.ready.Store(true)
			if !reportedUp {
				reportedUp = true
				if d.logf != nil {
					d.logf("WARP split: рукопожатие установлено")
				}
			}
			continue
		}
		if !reportedSlow && time.Since(started) > 12*time.Second {
			reportedSlow = true
			if d.logf != nil {
				d.logf("WARP split: рукопожатие не завершено · %s", cfg.Endpoint)
			}
		}
	}
}

func (d *WarpDialer) Ready() bool {
	return d != nil && !d.closed.Load() && d.ready.Load()
}

func (d *WarpDialer) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	if d == nil || d.closed.Load() {
		return nil, net.ErrClosed
	}
	host, portText, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	port, err := strconv.Atoi(portText)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("awg dialer: invalid port")
	}
	ip, err := resolveDialTarget(ctx, host, d.hasV6)
	if err != nil {
		return nil, err
	}
	full := tcpip.FullAddress{Addr: tcpip.AddrFromSlice(ip.AsSlice()), Port: uint16(port)}
	netProto := tcpip.NetworkProtocolNumber(ipv4.ProtocolNumber)
	if ip.Is6() {
		if !d.hasV6 {
			return nil, fmt.Errorf("awg dialer: ipv6 unavailable")
		}
		netProto = ipv6.ProtocolNumber
	}
	switch network {
	case "tcp", "tcp4", "tcp6":
		conn, derr := gonet.DialContextTCP(ctx, d.stack, full, netProto)
		if derr != nil {
			return nil, derr
		}
		return conn, nil
	case "udp", "udp4", "udp6":
		conn, derr := gonet.DialUDP(d.stack, nil, &full, netProto)
		if derr != nil {
			return nil, derr
		}
		return conn, nil
	default:
		return nil, fmt.Errorf("awg dialer: unsupported network %s", network)
	}
}

func resolveDialTarget(ctx context.Context, host string, hasV6 bool) (netip.Addr, error) {
	clean := host
	if len(clean) >= 2 && clean[0] == '[' && clean[len(clean)-1] == ']' {
		clean = clean[1 : len(clean)-1]
	}
	if addr, err := netip.ParseAddr(clean); err == nil {
		addr = addr.Unmap()
		if addr.Is6() && !hasV6 {
			return netip.Addr{}, fmt.Errorf("awg dialer: ipv6 unavailable")
		}
		return addr, nil
	}
	addrs, err := net.DefaultResolver.LookupNetIP(ctx, "ip", clean)
	if err != nil {
		return netip.Addr{}, err
	}
	var fallback netip.Addr
	for _, a := range addrs {
		a = a.Unmap()
		if a.Is4() {
			return a, nil
		}
		if a.Is6() && hasV6 && !fallback.IsValid() {
			fallback = a
		}
	}
	if fallback.IsValid() {
		return fallback, nil
	}
	return netip.Addr{}, fmt.Errorf("awg dialer: no usable address for %s", host)
}

func (d *WarpDialer) Close() {
	if d == nil {
		return
	}
	d.closeOnce.Do(func() {
		d.closed.Store(true)
		d.cancel()
		done := make(chan struct{})
		go func() {
			d.dev.Close()
			close(done)
		}()
		select {
		case <-done:
		case <-time.After(500 * time.Millisecond):
		}
		_ = d.tun.Close()
		d.stack.RemoveNIC(1)
		d.stack.Close()
		d.ep.Close()
		if d.logf != nil {
			d.logf("WARP split: остановлен")
		}
	})
}
