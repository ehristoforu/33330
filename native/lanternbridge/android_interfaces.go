//go:build android

package lanternbridge

import (
	"strings"

	box "github.com/sagernet/sing-box/experimental/libbox"
)

// GetInterfaces feeds sing-box's NetworkInterfaces() path: the outbound
// dialer picks the egress interface from this list (selectInterfaces), so it
// must be populated even though Go's net.Interfaces() is banned on Android.
func (p *androidPlatform) GetInterfaces() (box.NetworkInterfaceIterator, error) {
	ifaces, err := enumerateInterfaces()
	if err != nil {
		return nil, err
	}
	items := make([]*box.NetworkInterface, 0, len(ifaces))
	for i := range ifaces {
		iface := &ifaces[i]
		var addrs []string
		for _, addr := range iface.Addrs {
			addrs = append(addrs, addr.String())
		}
		items = append(items, &box.NetworkInterface{
			Index:     int32(iface.Index),
			MTU:       int32(iface.MTU),
			Name:      iface.Name,
			Addresses: newStringIterator(addrs),
			Flags:     int32(iface.Flags),
			Type:      interfaceType(iface.Name),
		})
	}
	return &networkInterfaceIterator{items: items}, nil
}

func interfaceType(name string) int32 {
	switch {
	case strings.HasPrefix(name, "wlan"), name == "eth0":
		return box.InterfaceTypeWIFI
	case strings.HasPrefix(name, "rmnet"), strings.HasPrefix(name, "ccmni"),
		strings.HasPrefix(name, "usb"):
		return box.InterfaceTypeCellular
	default:
		return box.InterfaceTypeOther
	}
}

type networkInterfaceIterator struct {
	items []*box.NetworkInterface
	next  int
}

func (i *networkInterfaceIterator) HasNext() bool { return i.next < len(i.items) }

func (i *networkInterfaceIterator) Next() *box.NetworkInterface {
	if !i.HasNext() {
		return nil
	}
	item := i.items[i.next]
	i.next++
	return item
}

type stringIterator struct {
	values []string
	next   int
}

var _ box.StringIterator = (*stringIterator)(nil)

func newStringIterator(values []string) *stringIterator { return &stringIterator{values: values} }

func (s *stringIterator) Len() int32    { return int32(len(s.values)) }
func (s *stringIterator) HasNext() bool { return s.next < len(s.values) }

func (s *stringIterator) Next() string {
	if !s.HasNext() {
		return ""
	}
	value := s.values[s.next]
	s.next++
	return value
}
