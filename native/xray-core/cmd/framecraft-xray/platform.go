package main

import (
	"errors"
	"net"
	"net/netip"
	"strings"
	"sync"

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
	return newResolverTransport(p.dnsServers, p.hasGlobalIPv6)
}

func (p *goPlatform) hasGlobalIPv6() bool {
	if p.platformFile != "" {
		if snapshot, err := readPlatformSnapshot(p.platformFile); err == nil {
			for _, iface := range snapshot.Interfaces {
				for _, raw := range iface.Addresses {
					prefix, err := netip.ParsePrefix(strings.TrimSpace(raw))
					if err != nil {
						continue
					}
					addr := prefix.Addr()
					if addr.Is6() && addr.IsGlobalUnicast() && !addr.IsLinkLocalUnicast() {
						return true
					}
				}
			}
			return false
		}
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return false
	}
	for idx := range ifaces {
		if ifaces[idx].Flags&net.FlagUp == 0 || ifaces[idx].Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := ifaces[idx].Addrs()
		if err != nil {
			continue
		}
		for _, addr := range addrs {
			ipNet, ok := addr.(*net.IPNet)
			if !ok {
				continue
			}
			ip := ipNet.IP
			if ip.To4() == nil && ip.IsGlobalUnicast() && !ip.IsLinkLocalUnicast() {
				return true
			}
		}
	}
	return false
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
		items = append(items, &mobile.NetworkInterface{
			Index:     int32(iface.Index),
			MTU:       int32(iface.MTU),
			Name:      iface.Name,
			Addresses: &stringIter{values: addresses},
			DNSServer: &stringIter{},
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
		items = append(items, &mobile.NetworkInterface{
			Index:     iface.Index,
			MTU:       iface.MTU,
			Name:      iface.Name,
			Addresses: &stringIter{values: addresses},
			DNSServer: &stringIter{},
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
