package main

import (
	"bufio"
	"fmt"
	"io"
	"net"
	"sync"
	"time"
)

type udpAssoc struct {
	p      *SOCKSProxy
	relay  *net.UDPConn
	client *net.UDPAddr

	mu    sync.Mutex
	flow  map[string]*udpFlow
	close chan struct{}
	once  sync.Once
}

type udpFlow struct {
	conn interface {
		Read([]byte) (int, error)
		Write([]byte) (int, error)
		Close() error
	}
}

func (p *SOCKSProxy) socksUDPAssociate(c net.Conn, br *bufio.Reader, host string, port int) {
	if p.vn.forward != "" {
		_, _ = c.Write(socksReply(0x07, nil, 0))
		return
	}
	// The patched mobile core reserves and advertises its source port before authentication.
	ip := net.ParseIP(host)
	if ip == nil || !ip.IsLoopback() || port < 1 || port > 65535 {
		_, _ = c.Write(socksReply(0x02, nil, 0))
		return
	}
	relay, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		_, _ = c.Write(socksReply(0x01, nil, 0))
		return
	}
	la := relay.LocalAddr().(*net.UDPAddr)
	if _, err := c.Write(socksReply(0x00, net.IPv4(127, 0, 0, 1), la.Port)); err != nil {
		_ = relay.Close()
		return
	}

	client := &net.UDPAddr{IP: ip, Port: port}
	_ = c.SetDeadline(time.Time{})

	a := &udpAssoc{
		p:      p,
		relay:  relay,
		client: client,
		flow:   map[string]*udpFlow{},
		close:  make(chan struct{}),
	}
	var wg sync.WaitGroup
	wg.Add(1)
	go func() { defer wg.Done(); a.readLoop() }()

	_, _ = io.Copy(io.Discard, c)
	a.stop()
	wg.Wait()
}

func (a *udpAssoc) stop() {
	a.once.Do(func() {
		close(a.close)
		_ = a.relay.Close()
		a.mu.Lock()
		for _, f := range a.flow {
			_ = f.conn.Close()
		}
		a.flow = nil
		a.mu.Unlock()
	})
}

func (a *udpAssoc) readLoop() {
	buf := make([]byte, 65535)
	for {
		n, from, err := a.relay.ReadFromUDP(buf)
		if err != nil {
			return
		}
		if n < 4 {
			continue
		}
		host, port, hdrLen, err := parseSOCKSUDPHeader(buf[:n])
		if err != nil {
			continue
		}
		a.mu.Lock()
		if !from.IP.IsLoopback() || (a.client != nil && (!a.client.IP.Equal(from.IP) || a.client.Port != from.Port)) {
			a.mu.Unlock()
			continue
		}
		client := a.client
		a.mu.Unlock()
		if client == nil || client.Port == 0 {
			continue
		}

		if a.p.vn == nil {
			continue
		}
		ip, err := a.p.vn.lookupIP(host)
		if err != nil {
			continue
		}
		key := fmt.Sprintf("%s:%d", ip, port)
		f, err := a.getFlow(key, ip, port)
		if err != nil {
			continue
		}
		if _, err := f.conn.Write(buf[hdrLen:n]); err != nil {
			a.dropFlow(key)
		}
	}
}

func (a *udpAssoc) getFlow(key string, ip net.IP, port int) (*udpFlow, error) {
	a.mu.Lock()
	if a.flow == nil {
		a.mu.Unlock()
		return nil, fmt.Errorf("assoc closed")
	}
	if f, ok := a.flow[key]; ok {
		a.mu.Unlock()
		return f, nil
	}
	a.mu.Unlock()

	f := &udpFlow{}
	var conn net.Conn
	if a.p.vn.forwardUDP != "" {
		forwarded, err := net.Dial("udp", a.p.vn.forwardUDP)
		if err != nil {
			return nil, err
		}
		conn = forwarded
	} else {
		tunneled, err := a.p.vn.dialUDP(ip, port)
		if err != nil {
			return nil, err
		}
		conn = tunneled
	}
	f.conn = conn
	a.mu.Lock()
	if a.flow == nil {
		a.mu.Unlock()
		_ = conn.Close()
		return nil, fmt.Errorf("assoc closed")
	}
	a.flow[key] = f
	a.mu.Unlock()

	go a.flowReader(key, conn, ip, port)
	return f, nil
}

func (a *udpAssoc) dropFlow(key string) {
	a.mu.Lock()
	if f, ok := a.flow[key]; ok {
		delete(a.flow, key)
		a.mu.Unlock()
		_ = f.conn.Close()
		return
	}
	a.mu.Unlock()
}

func (a *udpAssoc) flowReader(key string, conn interface {
	Read([]byte) (int, error)
	Close() error
}, ip net.IP, port int) {
	defer a.dropFlow(key)
	buf := make([]byte, 65535)
	for {
		select {
		case <-a.close:
			return
		default:
		}
		n, err := conn.Read(buf)
		if err != nil {
			return
		}
		pkt := buildSOCKSUDPHeader(ip, port, buf[:n])
		a.mu.Lock()
		client := a.client
		a.mu.Unlock()
		if client == nil {
			return
		}
		if _, err := a.relay.WriteToUDP(pkt, client); err != nil {
			return
		}
	}
}
