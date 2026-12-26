package main

import (
	"net"
	"sort"
	"strings"
	"time"

	"RawlineCore/mobile"
)

func (p *goPlatform) StartDefaultInterfaceMonitor(listener mobile.InterfaceUpdateListener) error {
	if listener == nil {
		return nil
	}
	stop := make(chan struct{})
	p.mu.Lock()
	if previous, ok := p.monitors[listener]; ok {
		close(previous)
	}
	p.monitors[listener] = stop
	p.mu.Unlock()
	ready := make(chan struct{})
	go p.monitor(listener, stop, ready)
	<-ready
	return nil
}

func (p *goPlatform) CloseDefaultInterfaceMonitor(listener mobile.InterfaceUpdateListener) error {
	p.mu.Lock()
	if stop, ok := p.monitors[listener]; ok {
		close(stop)
		delete(p.monitors, listener)
	}
	p.mu.Unlock()
	return nil
}

func (p *goPlatform) monitor(listener mobile.InterfaceUpdateListener, stop <-chan struct{}, ready chan<- struct{}) {
	var lastName string
	var lastIndex int32 = -2
	var lastMetered bool
	initialized := false
	emit := func() {
		def, ok := p.currentDefault()
		name, index, metered := "", int32(-1), false
		if ok && def != nil && def.Name != "" && def.Index >= 0 {
			name, index, metered = def.Name, def.Index, def.Metered
		}
		if initialized && name == lastName && index == lastIndex && metered == lastMetered {
			return
		}
		initialized = true
		lastName, lastIndex, lastMetered = name, index, metered
		listener.UpdateDefaultInterface(name, index, metered, false)
	}
	emit()
	close(ready)
	ticker := time.NewTicker(1500 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case <-stop:
			return
		case <-ticker.C:
			emit()
		}
	}
}

func (p *goPlatform) currentDefault() (*platformDefault, bool) {
	if p.platformFile != "" {
		snapshot, err := readPlatformSnapshot(p.platformFile)
		if err == nil {
			if snapshot.Default == nil || snapshot.Default.Name == "" || snapshot.Default.Index < 0 {
				return nil, true
			}
			return snapshot.Default, true
		}
	}
	return detectGoDefault(), false
}

func interfaceTypeForName(name string) int32 {
	lower := strings.ToLower(name)
	switch {
	case strings.HasPrefix(lower, "wlan"), strings.HasPrefix(lower, "wifi"):
		return mobile.InterfaceTypeWIFI
	case strings.HasPrefix(lower, "rmnet"), strings.HasPrefix(lower, "ccmni"), strings.HasPrefix(lower, "pdp"), strings.HasPrefix(lower, "radio"):
		return mobile.InterfaceTypeCellular
	case strings.HasPrefix(lower, "eth"):
		return mobile.InterfaceTypeEthernet
	default:
		return mobile.InterfaceTypeOther
	}
}

func detectGoDefault() *platformDefault {
	conn, err := net.Dial("udp4", "8.8.8.8:53")
	if err == nil {
		local, ok := conn.LocalAddr().(*net.UDPAddr)
		_ = conn.Close()
		if ok {
			if iface := interfaceForIP(local.IP); iface != nil {
				return &platformDefault{Name: iface.Name, Index: int32(iface.Index), Type: interfaceTypeForName(iface.Name), Metered: interfaceTypeForName(iface.Name) == mobile.InterfaceTypeCellular}
			}
		}
	}
	if name := defaultRouteInterface(); name != "" {
		if iface, err := net.InterfaceByName(name); err == nil {
			return &platformDefault{Name: iface.Name, Index: int32(iface.Index), Type: interfaceTypeForName(iface.Name), Metered: interfaceTypeForName(iface.Name) == mobile.InterfaceTypeCellular}
		}
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}
	bestIndex := -1
	bestRank := 99
	var best *net.Interface
	for idx := range ifaces {
		iface := &ifaces[idx]
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		if strings.HasPrefix(strings.ToLower(iface.Name), "tun") || strings.HasPrefix(strings.ToLower(iface.Name), "ipsec") {
			continue
		}
		addrs, _ := iface.Addrs()
		hasV4 := false
		for _, addr := range addrs {
			if ipNet, ok := addr.(*net.IPNet); ok && ipNet.IP.To4() != nil && !ipNet.IP.IsLoopback() && !ipNet.IP.IsLinkLocalUnicast() {
				hasV4 = true
				break
			}
		}
		if !hasV4 {
			continue
		}
		rank := 3
		kind := interfaceTypeForName(iface.Name)
		if kind == mobile.InterfaceTypeWIFI {
			rank = 0
		} else if kind == mobile.InterfaceTypeEthernet {
			rank = 1
		} else if kind == mobile.InterfaceTypeCellular {
			rank = 2
		}
		if rank < bestRank {
			bestRank = rank
			bestIndex = iface.Index
			best = iface
		}
	}
	if best == nil {
		return nil
	}
	return &platformDefault{Name: best.Name, Index: int32(bestIndex), Type: interfaceTypeForName(best.Name), Metered: interfaceTypeForName(best.Name) == mobile.InterfaceTypeCellular}
}

func interfaceForIP(ip net.IP) *net.Interface {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}
	for idx := range ifaces {
		addrs, _ := ifaces[idx].Addrs()
		for _, addr := range addrs {
			if ipNet, ok := addr.(*net.IPNet); ok && ipNet.IP.Equal(ip) {
				return &ifaces[idx]
			}
		}
	}
	return nil
}

func defaultRouteInterface() string {
	raw, err := readTextFile("/proc/net/route")
	if err != nil {
		return ""
	}
	type route struct {
		name   string
		metric int
	}
	var routes []route
	for _, line := range strings.Split(raw, "\n")[1:] {
		fields := strings.Fields(line)
		if len(fields) < 8 || fields[1] != "00000000" {
			continue
		}
		if flags, err := parseHex(fields[3]); err != nil || flags&0x1 == 0 {
			continue
		}
		metric, _ := parseHex(fields[6])
		routes = append(routes, route{name: fields[0], metric: metric})
	}
	if len(routes) == 0 {
		return ""
	}
	sort.Slice(routes, func(i, j int) bool { return routes[i].metric < routes[j].metric })
	return routes[0].name
}
