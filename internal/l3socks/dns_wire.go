package l3socks

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net/netip"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
)

func (r *resolver) exchangeUDP(ctx context.Context, server netip.Addr, query []byte) ([]byte, error) {
	conn, err := gonet.DialUDP(r.stack, nil, ptrFullAddr(fullAddr(server, dnsPort)), networkFor(server))
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	deadline := time.Now().Add(r.timeout)
	if d, ok := ctx.Deadline(); ok && d.Before(deadline) {
		deadline = d
	}
	_ = conn.SetDeadline(deadline)
	if _, err := conn.Write(query); err != nil {
		return nil, err
	}
	buf := make([]byte, dnsUDPBuffer)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}

func ptrFullAddr(addr tcpip.FullAddress) *tcpip.FullAddress {
	return &addr
}

func (r *resolver) exchangeTCP(ctx context.Context, server netip.Addr, query []byte) ([]byte, error) {
	dctx, cancel := context.WithTimeout(ctx, r.timeout)
	defer cancel()
	conn, err := gonet.DialContextTCP(dctx, r.stack, fullAddr(server, dnsPort), networkFor(server))
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	if deadline, ok := dctx.Deadline(); ok {
		_ = conn.SetDeadline(deadline)
	}
	frame := make([]byte, 2+len(query))
	binary.BigEndian.PutUint16(frame[:2], uint16(len(query)))
	copy(frame[2:], query)
	if _, err := conn.Write(frame); err != nil {
		return nil, err
	}
	head := make([]byte, 2)
	if _, err := io.ReadFull(conn, head); err != nil {
		return nil, err
	}
	size := int(binary.BigEndian.Uint16(head))
	if size <= 0 {
		return nil, errors.New("DNS: пустой TCP-ответ")
	}
	reply := make([]byte, size)
	if _, err := io.ReadFull(conn, reply); err != nil {
		return nil, err
	}
	return reply, nil
}

func packQuery(id uint16, host string, qtype dnsmessage.Type) ([]byte, error) {
	name, err := dnsmessage.NewName(host + ".")
	if err != nil {
		return nil, fmt.Errorf("DNS: имя: %w", err)
	}
	msg := dnsmessage.Message{
		Header: dnsmessage.Header{ID: id, RecursionDesired: true},
		Questions: []dnsmessage.Question{{
			Name:  name,
			Type:  qtype,
			Class: dnsmessage.ClassINET,
		}},
	}
	return msg.Pack()
}

func (r *resolver) parseReply(data []byte, id uint16) ([]netip.Addr, uint32, bool, error) {
	var p dnsmessage.Parser
	header, err := p.Start(data)
	if err != nil {
		return nil, 0, false, fmt.Errorf("DNS: разбор: %w", err)
	}
	if header.ID != id {
		return nil, 0, false, errors.New("DNS: несовпадение идентификатора")
	}
	if header.RCode != dnsmessage.RCodeSuccess {
		return nil, 0, false, fmt.Errorf("DNS: код ответа %s", header.RCode)
	}
	if err := p.SkipAllQuestions(); err != nil {
		return nil, 0, false, fmt.Errorf("DNS: вопросы: %w", err)
	}
	var addrs []netip.Addr
	var ttl uint32
	for {
		answer, err := p.AnswerHeader()
		if err == dnsmessage.ErrSectionDone {
			break
		}
		if err != nil {
			return nil, 0, false, fmt.Errorf("DNS: ответ: %w", err)
		}
		switch answer.Type {
		case dnsmessage.TypeA:
			res, rerr := p.AResource()
			if rerr != nil {
				return nil, 0, false, fmt.Errorf("DNS: A: %w", rerr)
			}
			addr := netip.AddrFrom4(res.A)
			if r.allowed(addr) {
				addrs = append(addrs, addr)
			}
			ttl = minTTL(ttl, answer.TTL)
		case dnsmessage.TypeAAAA:
			res, rerr := p.AAAAResource()
			if rerr != nil {
				return nil, 0, false, fmt.Errorf("DNS: AAAA: %w", rerr)
			}
			addr := netip.AddrFrom16(res.AAAA)
			if r.allowed(addr) {
				addrs = append(addrs, addr)
			}
			ttl = minTTL(ttl, answer.TTL)
		default:
			if err := p.SkipAnswer(); err != nil {
				return nil, 0, false, fmt.Errorf("DNS: пропуск: %w", err)
			}
		}
	}
	if ttl < dnsMinTTL {
		ttl = dnsMinTTL
	}
	if ttl > dnsMaxTTL {
		ttl = dnsMaxTTL
	}
	return addrs, ttl, header.Truncated, nil
}

func minTTL(current, candidate uint32) uint32 {
	if current == 0 || candidate < current {
		return candidate
	}
	return current
}
