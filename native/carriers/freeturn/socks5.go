package main

import (
	"bufio"
	"context"
	"crypto/subtle"
	"io"
	"net"
	"time"
)

type SOCKSProxy struct {
	vn        *virtualNet
	socksUser string
	socksPass string
	logf      func(string, ...any)
}

func (p *SOCKSProxy) handleSOCKS(c net.Conn) {
	defer c.Close()
	br := bufio.NewReaderSize(c, 64<<10)
	_ = c.SetDeadline(time.Now().Add(20 * time.Second))

	// SOCKS5 greeting
	hdr := make([]byte, 2)
	if _, err := io.ReadFull(br, hdr); err != nil || hdr[0] != 5 {
		return
	}
	methods := make([]byte, int(hdr[1]))
	if _, err := io.ReadFull(br, methods); err != nil {
		return
	}

	needAuth := p.socksUser != "" || p.socksPass != ""
	hasUserPass := false
	hasNoAuth := false
	for _, m := range methods {
		if m == 0x02 {
			hasUserPass = true
		}
		if m == 0x00 {
			hasNoAuth = true
		}
	}

	if needAuth {
		if !hasUserPass {
			_, _ = c.Write([]byte{5, 0xFF})
			return
		}
		if _, err := c.Write([]byte{5, 0x02}); err != nil {
			return
		}
		// Subnegotiation RFC 1929
		authHdr := make([]byte, 2)
		if _, err := io.ReadFull(br, authHdr); err != nil || authHdr[0] != 1 {
			return
		}
		uLen := int(authHdr[1])
		uBuf := make([]byte, uLen)
		if _, err := io.ReadFull(br, uBuf); err != nil {
			return
		}
		var pLenByte [1]byte
		if _, err := io.ReadFull(br, pLenByte[:]); err != nil {
			return
		}
		pLen := int(pLenByte[0])
		pBuf := make([]byte, pLen)
		if _, err := io.ReadFull(br, pBuf); err != nil {
			return
		}

		userOk := subtle.ConstantTimeCompare(uBuf, []byte(p.socksUser)) == 1
		passOk := subtle.ConstantTimeCompare(pBuf, []byte(p.socksPass)) == 1
		if !userOk || !passOk {
			_, _ = c.Write([]byte{1, 1})
			return
		}
		if _, err := c.Write([]byte{1, 0}); err != nil {
			return
		}
	} else {
		if !hasNoAuth {
			_, _ = c.Write([]byte{5, 0xFF})
			return
		}
		if _, err := c.Write([]byte{5, 0x00}); err != nil {
			return
		}
	}

	// Request
	req := make([]byte, 4)
	if _, err := io.ReadFull(br, req); err != nil || req[0] != 5 {
		return
	}
	cmd := req[1]
	host, port, err := readSOCKSAddr(br, req[3])
	if err != nil {
		_, _ = c.Write(socksReply(0x01, nil, 0))
		return
	}

	switch cmd {
	case 0x01: // CONNECT
		p.socksConnect(c, br, host, port)
	case 0x03: // UDP ASSOCIATE
		p.socksUDPAssociate(c, br, host, port)
	default:
		_, _ = c.Write(socksReply(0x07, nil, 0)) // command not supported
	}
}

func (p *SOCKSProxy) socksConnect(c net.Conn, br *bufio.Reader, host string, port int) {
	if p.vn == nil {
		_, _ = c.Write(socksReply(0x01, nil, 0))
		return
	}
	if p.vn.forward != "" {
		remote, err := net.DialTimeout("tcp", p.vn.forward, 30*time.Second)
		if err != nil {
			p.logf("socks forward: %v", err)
			_, _ = c.Write(socksReply(0x05, nil, 0))
			return
		}
		_, _ = c.Write(socksReply(0x00, nil, 0))
		_ = c.SetDeadline(time.Time{})
		bridge(c, br, remote)
		return
	}
	if p.vn.stack == nil {
		_, _ = c.Write(socksReply(0x07, nil, 0))
		return
	}
	ip, err := p.vn.lookupIP(host)
	if err != nil {
		p.logf("socks resolve %q: %v", host, err)
		_, _ = c.Write(socksReply(0x04, nil, 0))
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	remote, err := p.vn.dialTCP(ctx, ip, port)
	cancel()
	if err != nil {
		p.logf("socks connect %s:%d: %v", ip, port, err)
		_, _ = c.Write(socksReply(0x05, nil, 0))
		return
	}
	if la, ok := remote.LocalAddr().(*net.TCPAddr); ok {
		_, _ = c.Write(socksReply(0x00, la.IP, la.Port))
	} else {
		_, _ = c.Write(socksReply(0x00, nil, 0))
	}
	_ = c.SetDeadline(time.Time{})
	bridge(c, br, remote)
}
