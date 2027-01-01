//go:build android

package lanternbridge

import (
	"encoding/json"
	"errors"
	"fmt"
	"time"

	box "github.com/sagernet/sing-box/experimental/libbox"
)

// The remaining surface is unused by the novpn build; stubs keep the tunnel
// constructor on its platform path without pulling in Android runtime APIs.

var errUnsupported = errors.New("unsupported by the Lantern sidecar platform")

func (p *androidPlatform) LocalDNSTransport() box.LocalDNSTransport { return nil }
func (p *androidPlatform) UsePlatformAutoDetectInterfaceControl() bool {
	return false
}
func (p *androidPlatform) AutoDetectInterfaceControl(fd int32) error { return nil }

// OpenTun is the official-app data path, reference semantics: sing-tun calls
// this DURING the tunnel start, and the platform answers with a freshly
// established VpnService fd built from the ENGINE'S OWN TunOptions — exactly
// what getlantern/lantern's LanternVpnService.openTun does with
// createVPNBuilder(tunOptions). The split-process twin relays the serialized
// options over the handoff socket; the app mirrors createVPNBuilder,
// closes any previous interface first (the reference's stale-descriptor
// comment), establish()es and returns the fd via SCM_RIGHTS.
func (p *androidPlatform) OpenTun(options box.TunOptions) (int32, error) {
	payload, err := serializeTunOptions(options)
	if err != nil {
		platformLog("tun handoff refused: " + err.Error())
		return -1, err
	}
	fd, err := requestTun(payload, 120*time.Second)
	if err != nil {
		platformLog("tun handoff refused: " + err.Error())
		return -1, err
	}
	platformLog(fmt.Sprintf("tun handoff: passing fd %d to sing-box (mtu=%d auto-route=%v)",
		fd, options.GetMTU(), options.GetAutoRoute()))
	return int32(fd), nil
}

// tunRequestOptions is the OPEN payload the app's Builder mirror consumes —
// the exact field set the reference's createVPNBuilder reads from TunOptions.
type tunRequestOptions struct {
	MTU          int32    `json:"mtu"`
	Inet4Address []string `json:"inet4_address"` // "10.10.1.1/30"
	Inet6Address []string `json:"inet6_address"` // "fdfe:dcba:9876::1/126"
	AutoRoute    bool     `json:"auto_route"`
	DNSServers   []string `json:"dns_servers"`
	Routes4      []string `json:"routes4"`       // inet4_route_address
	Routes6      []string `json:"routes6"`       // inet6_route_address
	Excludes4    []string `json:"excludes4"`     // inet4_route_exclude_address
	Excludes6    []string `json:"excludes6"`     // inet6_route_exclude_address
	RouteRanges4 []string `json:"route_ranges4"` // pre-TIRAMISU fallback
	RouteRanges6 []string `json:"route_ranges6"`
}

func serializeTunOptions(options box.TunOptions) ([]byte, error) {
	req := tunRequestOptions{
		MTU:       options.GetMTU(),
		AutoRoute: options.GetAutoRoute(),
	}
	var err error
	if req.Inet4Address, err = routePrefixes(options.GetInet4Address()); err != nil {
		return nil, err
	}
	if req.Inet6Address, err = routePrefixes(options.GetInet6Address()); err != nil {
		return nil, err
	}
	if req.Routes4, err = routePrefixes(options.GetInet4RouteAddress()); err != nil {
		return nil, err
	}
	if req.Routes6, err = routePrefixes(options.GetInet6RouteAddress()); err != nil {
		return nil, err
	}
	if req.Excludes4, err = routePrefixes(options.GetInet4RouteExcludeAddress()); err != nil {
		return nil, err
	}
	if req.Excludes6, err = routePrefixes(options.GetInet6RouteExcludeAddress()); err != nil {
		return nil, err
	}
	if req.RouteRanges4, err = routePrefixes(options.GetInet4RouteRange()); err != nil {
		return nil, err
	}
	if req.RouteRanges6, err = routePrefixes(options.GetInet6RouteRange()); err != nil {
		return nil, err
	}
	if dnsIter, dnsErr := options.GetDNSServerAddress(); dnsErr == nil {
		for it := dnsIter; it.HasNext(); {
			req.DNSServers = append(req.DNSServers, it.Next())
		}
	}
	return json.Marshal(req)
}

func routePrefixes(iter box.RoutePrefixIterator) ([]string, error) {
	var out []string
	for iter.HasNext() {
		prefix := iter.Next()
		if prefix == nil {
			continue
		}
		out = append(out, prefix.String())
	}
	return out, nil
}
