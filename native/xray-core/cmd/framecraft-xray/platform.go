package main

import (
	"context"
	"errors"
	"net"
	"strings"
	"sync"
	"time"

	"RawlineCore/mobile"
)

type stringIter struct {
	values []string
}

func (i *stringIter) Len() int32 { return int32(len(i.values)) }

func (i *stringIter) HasNext() bool { return len(i.values) > 0 }

func (i *stringIter) Next() string {
	if len(i.values) == 0 {
		return ""
	}
	value := i.values[0]
	i.values = i.values[1:]
	return value
}

type interfaceIter struct {
	values []*mobile.NetworkInterface
}

func (i *interfaceIter) HasNext() bool { return len(i.values) > 0 }

func (i *interfaceIter) Next() *mobile.NetworkInterface {
	if len(i.values) == 0 {
		return nil
	}
	value := i.values[0]
	i.values = i.values[1:]
	return value
}

type goPlatform struct {
	dnsServers   []string
	platformFile string
	mu           sync.Mutex
	monitors     map[mobile.InterfaceUpdateListener]chan struct{}
}

func newGoPlatform(dnsServers []string, platformFile string) mobile.PlatformInterface {
	return &goPlatform{dnsServers: dnsServers, platformFile: platformFile, monitors: make(map[mobile.InterfaceUpdateListener]chan struct{})}
}

func (p *goPlatform) LocalDNSTransport() mobile.LocalDNSTransport {
	return &resolverTransport{servers: p.dnsServers}
}

type resolverTransport struct {
	servers []string
}

func (r *resolverTransport) Raw() bool {
	return false
}

func (r *resolverTransport) Exchange(ctx *mobile.ExchangeContext, message []byte) error {
	return errors.New("raw dns exchange is not supported")
}

func (r *resolverTransport) Lookup(ctx *mobile.ExchangeContext, network string, domain string) error {
	if len(r.servers) == 0 {
		return errors.New("no dns servers")
	}
	resolver := &net.Resolver{
		PreferGo: true,
		Dial: func(dialCtx context.Context, _, _ string) (net.Conn, error) {
			dialer := net.Dialer{Timeout: 4 * time.Second}
			var lastErr error
			for _, server := range r.servers {
				conn, err := dialer.DialContext(dialCtx, "udp", net.JoinHostPort(server, "53"))
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
	lookupCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	qtype := "ip"
	if network == "ip4" {
		qtype = "ip4"
	} else if network == "ip6" {
		qtype = "ip6"
	}
	ips, err := resolver.LookupIP(lookupCtx, qtype, strings.TrimSuffix(domain, "."))
	if err != nil {
		return err
	}
	lines := make([]string, 0, len(ips))
	for _, ip := range ips {
		lines = append(lines, ip.String())
	}
	if len(lines) == 0 {
		return errors.New("empty dns answer")
	}
	ctx.Success(strings.Join(lines, "\n"))
	return nil
}

func (p *goPlatform) UsePlatformAutoDetectInterfaceControl() bool {
	return false
}

func (p *goPlatform) AutoDetectInterfaceControl(fd int32) error {
	return nil
}

func (p *goPlatform) OpenTun(options mobile.TunOptions) (int32, error) {
	return -1, errors.New("tun is handled by the Android VPN service")
}

func (p *goPlatform) UseProcFS() bool {
	return false
}

func (p *goPlatform) FindConnectionOwner(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (*mobile.ConnectionOwner, error) {
	return nil, errors.New("connection owner lookup is not available")
}

func (p *goPlatform) PackageNamesByUid(uid int32) (mobile.StringIterator, error) {
	return &stringIter{}, nil
}

func (p *goPlatform) GetInterfaces() (mobile.NetworkInterfaceIterator, error) {
	if p.platformFile != "" {
		snapshot, err := readPlatformSnapshot(p.platformFile)
		if err == nil && len(snapshot.Interfaces) > 0 {
			return &interfaceIter{values: p.snapshotInterfaces(snapshot)}, nil
		}
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return &interfaceIter{}, nil
	}
	items := make([]*mobile.NetworkInterface, 0, len(ifaces))
	for _, iface := range ifaces {
		addrs, _ := iface.Addrs()
		addresses := make([]string, 0, len(addrs))
		for _, addr := range addrs {
			if prefix := sanitizePrefix(addr.String()); prefix != "" {
				addresses = append(addresses, prefix)
			}
		}
		if len(addresses) == 0 {
			continue
		}
		var dns []string
		if iface.Flags&net.FlagUp != 0 && iface.Flags&net.FlagLoopback == 0 {
			dns = p.dnsServers
		}
		items = append(items, &mobile.NetworkInterface{
			Index:     int32(iface.Index),
			MTU:       int32(iface.MTU),
			Name:      iface.Name,
			Addresses: &stringIter{values: addresses},
			DNSServer: &stringIter{values: dns},
			Gateway:   &stringIter{},
			Type:      interfaceTypeForName(iface.Name),
			Flags:     int32(iface.Flags),
			Metered:   interfaceTypeForName(iface.Name) == mobile.InterfaceTypeCellular,
		})
	}
	return &interfaceIter{values: items}, nil
}

func (p *goPlatform) snapshotInterfaces(snapshot *platformSnapshot) []*mobile.NetworkInterface {
	items := make([]*mobile.NetworkInterface, 0, len(snapshot.Interfaces))
	for _, iface := range snapshot.Interfaces {
		addresses := make([]string, 0, len(iface.Addresses))
		for _, addr := range iface.Addresses {
			if prefix := sanitizePrefix(addr); prefix != "" {
				addresses = append(addresses, prefix)
			}
		}
		if len(addresses) == 0 || iface.Name == "" || iface.Index < 0 {
			continue
		}
		dns := iface.DNS
		if len(dns) == 0 && iface.Flags&0x41 == 0x41 && iface.Flags&0x8 == 0 {
			dns = p.dnsServers
		}
		items = append(items, &mobile.NetworkInterface{
			Index:     iface.Index,
			MTU:       iface.MTU,
			Name:      iface.Name,
			Addresses: &stringIter{values: addresses},
			DNSServer: &stringIter{values: dns},
			Gateway:   &stringIter{values: iface.Gateways},
			Type:      iface.Type,
			Flags:     iface.Flags,
			Metered:   iface.Metered,
		})
	}
	return items
}

func (p *goPlatform) ReadWIFIState() *mobile.WIFIState {
	return mobile.NewWIFIState("", "")
}

func (p *goPlatform) ClearDNSCache() {}

func (p *goPlatform) SendNotification(notification *mobile.Notification) error {
	return nil
}

func (p *goPlatform) CancelNotification(identifier string, typeID int32) error {
	return nil
}
