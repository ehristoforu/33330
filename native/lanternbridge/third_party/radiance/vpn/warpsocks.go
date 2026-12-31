package vpn

import (
	"log/slog"
	"net"
	"os"
	"reflect"
	"strconv"
	"strings"

	C "github.com/sagernet/sing-box/constant"
	O "github.com/sagernet/sing-box/option"

	"github.com/getlantern/radiance/servers"
)

const warpSocksTag = "framecraft-warp"

func warpSocksEndpoint() (string, int, bool) {
	endpoint := strings.TrimSpace(os.Getenv("FRAMECRAFT_WARP_SOCKS"))
	if endpoint == "" {
		return "", 0, false
	}
	host, portText, err := net.SplitHostPort(endpoint)
	if err != nil {
		slog.Warn("invalid WARP SOCKS endpoint", "error", err)
		return "", 0, false
	}
	port, err := strconv.Atoi(portText)
	if err != nil || port <= 0 || port > 65535 {
		slog.Warn("invalid WARP SOCKS port", "endpoint", endpoint)
		return "", 0, false
	}
	return host, port, true
}

func warpSocksEnabled() bool {
	_, _, ok := warpSocksEndpoint()
	return ok
}

func cloneDialerOptions(options any) (any, O.DialerOptionsWrapper, bool) {
	wrapper, ok := options.(O.DialerOptionsWrapper)
	if !ok {
		return options, nil, false
	}
	value := reflect.ValueOf(options)
	if value.Kind() != reflect.Pointer || value.IsNil() {
		return options, nil, false
	}
	clone := reflect.New(value.Elem().Type())
	clone.Elem().Set(value.Elem())
	cloned, ok := clone.Interface().(O.DialerOptionsWrapper)
	if !ok {
		return options, nil, false
	}
	return clone.Interface(), cloned, true
}

func cloneWithDetour(options any, detour string) (any, bool) {
	wrapper, ok := options.(O.DialerOptionsWrapper)
	if !ok {
		return options, false
	}
	if wrapper.TakeDialerOptions().Detour == detour {
		return options, false
	}
	cloned, clonedWrapper, ok := cloneDialerOptions(options)
	if !ok {
		return options, false
	}
	dialer := clonedWrapper.TakeDialerOptions()
	dialer.Detour = detour
	clonedWrapper.ReplaceDialerOptions(dialer)
	return cloned, true
}

func applyWarpOption(enabled bool, options any) (any, bool) {
	if enabled {
		return cloneWithDetour(options, warpSocksTag)
	}
	return cloneWithDetour(options, "")
}

func applyWarpSocks(opts *O.Options) {
	host, port, enabled := warpSocksEndpoint()
	outbounds := make([]O.Outbound, 0, len(opts.Outbounds)+1)
	for _, outbound := range opts.Outbounds {
		if outbound.Tag == warpSocksTag {
			continue
		}
		if outbound.Tag != "direct" && outbound.Tag != "block" {
			if next, changed := applyWarpOption(enabled, outbound.Options); changed {
				outbound.Options = next
			}
		}
		outbounds = append(outbounds, outbound)
	}
	endpoints := make([]O.Endpoint, 0, len(opts.Endpoints)+1)
	for _, endpoint := range opts.Endpoints {
		if endpoint.Tag == warpSocksTag {
			continue
		}
		if next, changed := applyWarpOption(enabled, endpoint.Options); changed {
			endpoint.Options = next
		}
		endpoints = append(endpoints, endpoint)
	}
	opts.Outbounds = outbounds
	opts.Endpoints = endpoints
	if !enabled {
		return
	}
	opts.Outbounds = append(opts.Outbounds, O.Outbound{
		Type: C.TypeSOCKS,
		Tag:  warpSocksTag,
		Options: &O.SOCKSOutboundOptions{
			ServerOptions: O.ServerOptions{Server: host, ServerPort: uint16(port)},
			Version:       "5",
		},
	})
	slog.Info("Routing Lantern outbounds through WARP SOCKS", "endpoint", host+":"+strconv.Itoa(port))
}

func applyWarpToServer(srv *servers.Server) *servers.Server {
	if srv.Tag == "direct" || srv.Tag == "block" || srv.Tag == warpSocksTag {
		return srv
	}
	enabled := warpSocksEnabled()
	switch opts := srv.Options.(type) {
	case O.Outbound:
		if next, changed := applyWarpOption(enabled, opts.Options); changed {
			opts.Options = next
			srv.Options = opts
		}
	case *O.Outbound:
		if opts != nil {
			if next, changed := applyWarpOption(enabled, opts.Options); changed {
				cp := *opts
				cp.Options = next
				srv.Options = &cp
			}
		}
	case O.Endpoint:
		if next, changed := applyWarpOption(enabled, opts.Options); changed {
			opts.Options = next
			srv.Options = opts
		}
	case *O.Endpoint:
		if opts != nil {
			if next, changed := applyWarpOption(enabled, opts.Options); changed {
				cp := *opts
				cp.Options = next
				srv.Options = &cp
			}
		}
	}
	return srv
}
