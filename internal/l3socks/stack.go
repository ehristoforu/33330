package l3socks

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"os"
	"strings"
	"time"

	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

func Start(file *os.File, cfg Config) (*Server, error) {
	if file == nil {
		return nil, errors.New("l3socks: файл канала не задан")
	}
	if cfg.MTU < 1280 || cfg.MTU > 1500 {
		cfg.MTU = 1280
	}
	if cfg.Listen == "" {
		cfg.Listen = "127.0.0.1:0"
	}
	if cfg.DialTimeout <= 0 {
		cfg.DialTimeout = 20 * time.Second
	}
	if cfg.Logf == nil {
		cfg.Logf = func(string, ...any) {}
	}
	v4, err := netip.ParseAddr(strings.TrimSpace(cfg.IPv4))
	if err != nil || !v4.Is4() {
		return nil, fmt.Errorf("l3socks: некорректный IPv4 %q", cfg.IPv4)
	}
	v4 = v4.Unmap()
	var v6 netip.Addr
	hasV6 := false
	if raw := strings.TrimSpace(cfg.IPv6); raw != "" {
		parsed, perr := netip.ParseAddr(raw)
		if perr != nil || !parsed.Is6() || parsed.Is4In6() || parsed.IsUnspecified() || parsed.IsLinkLocalUnicast() {
			return nil, fmt.Errorf("l3socks: некорректный IPv6 %q", cfg.IPv6)
		}
		v6 = parsed
		hasV6 = true
	}
	servers, err := parseDNSServers(cfg.DNS)
	if err != nil {
		return nil, err
	}

	opts := stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	}
	st := stack.New(opts)
	sack := tcpip.TCPSACKEnabled(true)
	if err := st.SetTransportProtocolOption(tcp.ProtocolNumber, &sack); err != nil {
		st.Close()
		return nil, fmt.Errorf("l3socks: TCP SACK: %v", err)
	}
	ep := channel.New(socksChannelSize, uint32(cfg.MTU), "")
	if err := st.CreateNIC(1, ep); err != nil {
		st.Close()
		return nil, fmt.Errorf("l3socks: NIC: %v", err)
	}
	_ = st.SetPromiscuousMode(1, true)
	_ = st.SetSpoofing(1, true)
	if err := st.AddProtocolAddress(1, tcpip.ProtocolAddress{
		Protocol:          ipv4.ProtocolNumber,
		AddressWithPrefix: tcpip.AddrFrom4(v4.As4()).WithPrefix(),
	}, stack.AddressProperties{}); err != nil {
		st.Close()
		return nil, fmt.Errorf("l3socks: IPv4: %v", err)
	}
	if hasV6 {
		if err := st.AddProtocolAddress(1, tcpip.ProtocolAddress{
			Protocol:          ipv6.ProtocolNumber,
			AddressWithPrefix: tcpip.AddrFrom16(v6.As16()).WithPrefix(),
		}, stack.AddressProperties{}); err != nil {
			st.Close()
			return nil, fmt.Errorf("l3socks: IPv6: %v", err)
		}
	}
	st.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: 1},
		{Destination: header.IPv6EmptySubnet, NIC: 1},
	})

	ln, err := net.Listen("tcp", cfg.Listen)
	if err != nil {
		st.Close()
		return nil, fmt.Errorf("l3socks: listen: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &Server{
		cfg:      cfg,
		file:     file,
		stack:    st,
		ep:       ep,
		resolver: newResolver(st, servers, true, hasV6, 4*time.Second),
		ln:       ln,
		ctx:      ctx,
		cancel:   cancel,
		hasIPv4:  true,
		hasIPv6:  hasV6,
	}
	s.wg.Add(3)
	go s.readLoop()
	go s.writeLoop()
	go s.acceptLoop()
	s.cfg.Logf("L3-SOCKS 127.0.0.1:%d · IPv4 %s · IPv6 %v · MTU %d", s.Port(), v4, hasV6, cfg.MTU)
	return s, nil
}

func parseDNSServers(raw []string) ([]netip.Addr, error) {
	var out []netip.Addr
	for _, item := range raw {
		clean := strings.TrimSpace(item)
		if clean == "" {
			continue
		}
		addr, err := netip.ParseAddr(clean)
		if err != nil || addr.IsUnspecified() {
			return nil, fmt.Errorf("l3socks: некорректный DNS %q", item)
		}
		out = append(out, addr.Unmap())
	}
	if len(out) == 0 {
		return nil, errors.New("l3socks: DNS-серверы не заданы")
	}
	return out, nil
}

func (s *Server) readLoop() {
	defer s.wg.Done()
	buf := make([]byte, 65535)
	for {
		n, err := s.file.Read(buf)
		if err != nil {
			if s.ctx.Err() == nil && !errors.Is(err, os.ErrClosed) {
				s.cfg.Logf("канал: чтение: %v", err)
				s.cancel()
			}
			return
		}
		if n <= 0 {
			continue
		}
		pkt := buf[:n]
		var proto tcpip.NetworkProtocolNumber
		switch pkt[0] >> 4 {
		case 4:
			proto = header.IPv4ProtocolNumber
		case 6:
			if !s.hasIPv6 {
				continue
			}
			proto = header.IPv6ProtocolNumber
		default:
			continue
		}
		data := append([]byte(nil), pkt...)
		pb := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(data)})
		s.ep.InjectInbound(proto, pb)
		pb.DecRef()
	}
}

func (s *Server) writeLoop() {
	defer s.wg.Done()
	for {
		pkt := s.ep.ReadContext(s.ctx)
		if pkt == nil {
			if s.ctx.Err() != nil {
				return
			}
			continue
		}
		view := pkt.ToView()
		pkt.DecRef()
		data := view.AsSlice()
		if len(data) > 0 {
			s.writeMu.Lock()
			_, err := s.file.Write(data)
			s.writeMu.Unlock()
			if err != nil {
				if s.ctx.Err() == nil && !errors.Is(err, os.ErrClosed) {
					s.cfg.Logf("канал: запись: %v", err)
					s.cancel()
				}
				view.Release()
				return
			}
		}
		view.Release()
	}
}
