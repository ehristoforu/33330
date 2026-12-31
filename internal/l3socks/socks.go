package l3socks

import (
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"sync"
)

func (s *Server) handshake(client net.Conn) (string, netip.Addr, uint16, bool) {
	head := make([]byte, 2)
	if _, err := io.ReadFull(client, head); err != nil || head[0] != socksVersion {
		return "", netip.Addr{}, 0, false
	}
	methods := make([]byte, int(head[1]))
	if _, err := io.ReadFull(client, methods); err != nil {
		return "", netip.Addr{}, 0, false
	}
	noAuth := false
	for _, method := range methods {
		if method == socksAuthNone {
			noAuth = true
			break
		}
	}
	if !noAuth {
		_, _ = client.Write([]byte{socksVersion, socksAuthNoMatch})
		return "", netip.Addr{}, 0, false
	}
	if _, err := client.Write([]byte{socksVersion, socksAuthNone}); err != nil {
		return "", netip.Addr{}, 0, false
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(client, req); err != nil || req[0] != socksVersion {
		return "", netip.Addr{}, 0, false
	}
	if req[1] != socksCmdConnect {
		_ = writeReply(client, socksRepCmdNotSupp)
		return "", netip.Addr{}, 0, false
	}
	var host string
	var addr netip.Addr
	switch req[3] {
	case socksAtypIPv4:
		raw := make([]byte, 4)
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", netip.Addr{}, 0, false
		}
		addr = netip.AddrFrom4([4]byte(raw))
	case socksAtypIPv6:
		raw := make([]byte, 16)
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", netip.Addr{}, 0, false
		}
		addr = netip.AddrFrom16([16]byte(raw)).Unmap()
	case socksAtypDomain:
		ln := make([]byte, 1)
		if _, err := io.ReadFull(client, ln); err != nil || ln[0] == 0 {
			_ = writeReply(client, socksRepFailure)
			return "", netip.Addr{}, 0, false
		}
		raw := make([]byte, int(ln[0]))
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", netip.Addr{}, 0, false
		}
		host = string(raw)
	default:
		_ = writeReply(client, socksRepAtypNotSupp)
		return "", netip.Addr{}, 0, false
	}
	portRaw := make([]byte, 2)
	if _, err := io.ReadFull(client, portRaw); err != nil {
		return "", netip.Addr{}, 0, false
	}
	return host, addr, binary.BigEndian.Uint16(portRaw), true
}

func writeReply(w io.Writer, rep byte) error {
	_, err := w.Write([]byte{socksVersion, rep, 0, socksAtypIPv4, 0, 0, 0, 0, 0, 0})
	return err
}

func relay(client net.Conn, remote net.Conn) {
	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		_, _ = io.Copy(remote, client)
		closeWrite(remote)
	}()
	go func() {
		defer wg.Done()
		_, _ = io.Copy(client, remote)
		closeWrite(client)
	}()
	wg.Wait()
}

func closeWrite(conn net.Conn) {
	if cw, ok := conn.(interface{ CloseWrite() error }); ok {
		_ = cw.CloseWrite()
	}
}
