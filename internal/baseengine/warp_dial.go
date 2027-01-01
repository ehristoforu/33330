package baseengine

import (
	"context"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"
)

func (r *warpRouter) dialTCP(ctx context.Context, ip netip.Addr, port int) (net.Conn, error) {
	network := "tcp4"
	if ip.Is6() {
		network = "tcp6"
	}
	return r.dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), strconv.Itoa(port)))
}

func (r *warpRouter) dialUDP(ctx context.Context, ip netip.Addr, port int) (net.Conn, error) {
	network := "udp4"
	if ip.Is6() {
		network = "udp6"
	}
	return r.dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), strconv.Itoa(port)))
}

func (e *Engine) tryWarpTCP(client net.Conn, target targetAddr, initial []byte) bool {
	warp := e.warpRouter()
	if warp == nil || warp.dialer == nil || !warp.dialer.Ready() {
		return false
	}
	ip := target.effectiveIP()
	if !ip.IsValid() {
		return false
	}
	ctx, cancel := context.WithTimeout(e.ctx, 8*time.Second)
	defer cancel()
	remote, err := warp.dialTCP(ctx, ip, target.Port)
	if err != nil {
		e.logLimited("warptcp", "WARP split: TCP %s:%d: %v", ip, target.Port, err)
		return false
	}
	if _, err := remote.Write(initial); err != nil {
		_ = remote.Close()
		_ = client.Close()
		return true
	}
	e.relayGeneric(client, remote)
	return true
}

func (e *Engine) relayPlain(client net.Conn, target targetAddr, initial []byte) {
	remote, err := e.dialTCP(nil, nil, target)
	if err != nil {
		_ = client.Close()
		return
	}
	if _, err := remote.Write(initial); err != nil {
		_ = remote.Close()
		_ = client.Close()
		return
	}
	e.relay(client, remote, nil, nil)
}

func closeWriteConn(c net.Conn) {
	if cw, ok := c.(interface{ CloseWrite() error }); ok {
		_ = cw.CloseWrite()
	}
}

func (e *Engine) relayGeneric(client, remote net.Conn) {
	var once sync.Once
	closeBoth := func() {
		once.Do(func() {
			_ = remote.Close()
			_ = client.Close()
		})
	}
	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		if err := copyStream(remote, client, e.stats.addTx); err != nil {
			closeBoth()
			return
		}
		closeWriteConn(remote)
	}()
	go func() {
		defer wg.Done()
		if err := copyStream(client, remote, e.stats.addRx); err != nil {
			closeBoth()
			return
		}
		closeWriteConn(client)
	}()
	wg.Wait()
	closeBoth()
}
