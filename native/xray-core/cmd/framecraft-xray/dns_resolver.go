package main

import (
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"strings"
	"time"

	"RawlineCore/mobile"

	"github.com/miekg/dns"
)

const (
	udpLookupTimeout = 1200 * time.Millisecond
	dotLookupTimeout = 3 * time.Second
)

var dotEndpoints = []struct {
	ip         string
	serverName string
}{
	{"77.88.8.8", "common.dot.dns.yandex.net"},
	{"1.1.1.1", "cloudflare-dns.com"},
	{"8.8.8.8", "dns.google"},
}

type resolverTransport struct {
	servers   []string
	allowIPv6 func() bool
}

func newResolverTransport(servers []string, allowIPv6 func() bool) *resolverTransport {
	filtered := make([]string, 0, len(servers))
	for _, server := range servers {
		addr, err := netip.ParseAddr(strings.TrimSpace(server))
		if err != nil {
			continue
		}
		addr = addr.Unmap()
		if addr.IsLoopback() || addr.IsLinkLocalUnicast() || addr.IsUnspecified() || addr.IsMulticast() {
			continue
		}
		filtered = append(filtered, addr.String())
	}
	return &resolverTransport{servers: filtered, allowIPv6: allowIPv6}
}

func (r *resolverTransport) Raw() bool {
	return false
}

func (r *resolverTransport) Exchange(ctx *mobile.ExchangeContext, message []byte) error {
	return errors.New("raw dns exchange is not supported")
}

func (r *resolverTransport) Lookup(ctx *mobile.ExchangeContext, network string, domain string) error {
	qtype := uint16(dns.TypeA)
	if network == "ip6" {
		if r.allowIPv6 != nil && !r.allowIPv6() {
			ctx.Success("")
			return nil
		}
		qtype = uint16(dns.TypeAAAA)
	}
	msg := new(dns.Msg)
	msg.SetQuestion(dns.Fqdn(strings.TrimSuffix(domain, ".")), qtype)
	msg.RecursionDesired = true
	addrs, err := resolveAddresses(msg, r.servers)
	if err != nil {
		return err
	}
	ctx.Success(strings.Join(addrs, "\n"))
	return nil
}

func resolveAddresses(msg *dns.Msg, servers []string) ([]string, error) {
	if addrs, done := lookupNetworkDNS(msg, servers); done {
		return addrs, nil
	}
	if addrs, done := lookupDoT(msg); done {
		return addrs, nil
	}
	return nil, errors.New("dns lookup failed")
}

type lookupResult struct {
	addrs []string
	done  bool
}

func lookupNetworkDNS(msg *dns.Msg, servers []string) ([]string, bool) {
	if len(servers) == 0 {
		return nil, false
	}
	results := make(chan lookupResult, len(servers))
	for _, server := range servers {
		go func(server string) {
			query := msg.Copy()
			client := &dns.Client{Net: "udp", Timeout: udpLookupTimeout}
			response, _, err := client.Exchange(query, net.JoinHostPort(server, "53"))
			if err != nil || response == nil {
				results <- lookupResult{}
				return
			}
			results <- dnsResponseResult(query, response)
		}(server)
	}
	var empty bool
	for i := 0; i < len(servers); i++ {
		result := <-results
		if !result.done {
			continue
		}
		if len(result.addrs) > 0 {
			return result.addrs, true
		}
		empty = true
	}
	return nil, empty
}

func lookupDoT(msg *dns.Msg) ([]string, bool) {
	ctx, cancel := context.WithTimeout(context.Background(), dotLookupTimeout)
	defer cancel()
	results := make(chan lookupResult, len(dotEndpoints))
	for _, endpoint := range dotEndpoints {
		go func(ip string, serverName string) {
			results <- dotExchange(ctx, ip, serverName, msg.Copy())
		}(endpoint.ip, endpoint.serverName)
	}
	var empty bool
	for i := 0; i < len(dotEndpoints); i++ {
		result := <-results
		if !result.done {
			continue
		}
		if len(result.addrs) > 0 {
			return result.addrs, true
		}
		empty = true
	}
	return nil, empty
}

func dotExchange(ctx context.Context, ip string, serverName string, msg *dns.Msg) lookupResult {
	dialer := &net.Dialer{Timeout: dotLookupTimeout}
	conn, err := tls.DialWithDialer(dialer, "tcp", net.JoinHostPort(ip, "853"), &tls.Config{ServerName: serverName})
	if err != nil {
		return lookupResult{}
	}
	defer conn.Close()
	if deadline, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(deadline)
	}
	packed, err := msg.Pack()
	if err != nil || len(packed) > 0xffff {
		return lookupResult{}
	}
	header := make([]byte, 2)
	binary.BigEndian.PutUint16(header, uint16(len(packed)))
	if _, err = conn.Write(append(header, packed...)); err != nil {
		return lookupResult{}
	}
	if _, err = io.ReadFull(conn, header); err != nil {
		return lookupResult{}
	}
	length := int(binary.BigEndian.Uint16(header))
	body := make([]byte, length)
	if _, err = io.ReadFull(conn, body); err != nil {
		return lookupResult{}
	}
	response := new(dns.Msg)
	if err = response.Unpack(body); err != nil {
		return lookupResult{}
	}
	return dnsResponseResult(msg, response)
}

func dnsResponseResult(msg *dns.Msg, response *dns.Msg) lookupResult {
	if !response.Response || response.Id != msg.Id {
		return lookupResult{}
	}
	switch response.Rcode {
	case dns.RcodeSuccess, dns.RcodeNameError:
	default:
		return lookupResult{}
	}
	qtype := msg.Question[0].Qtype
	addrs := make([]string, 0, len(response.Answer))
	for _, record := range response.Answer {
		switch value := record.(type) {
		case *dns.A:
			if qtype == dns.TypeA && value.A != nil {
				addrs = append(addrs, value.A.String())
			}
		case *dns.AAAA:
			if qtype == dns.TypeAAAA && value.AAAA != nil {
				addrs = append(addrs, value.AAAA.String())
			}
		}
	}
	return lookupResult{addrs: addrs, done: true}
}
