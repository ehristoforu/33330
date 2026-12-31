package vpn

import (
	"testing"

	C "github.com/sagernet/sing-box/constant"
	O "github.com/sagernet/sing-box/option"

	"github.com/getlantern/radiance/servers"
)

func TestApplyWarpSocksRoutesServerOutboundsAndEndpointsWithoutMutatingInput(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "127.0.0.1:1080")
	node := &O.SOCKSOutboundOptions{
		ServerOptions: O.ServerOptions{Server: "203.0.113.10", ServerPort: 443},
	}
	endpoint := &O.WireGuardEndpointOptions{}
	opts := &O.Options{
		Outbounds: []O.Outbound{
			{Type: C.TypeDirect, Tag: "direct", Options: &O.DirectOutboundOptions{}},
			{Type: C.TypeSOCKS, Tag: "node", Options: node},
		},
		Endpoints: []O.Endpoint{
			{Type: C.TypeWireGuard, Tag: "wg", Options: endpoint},
		},
	}
	applyWarpSocks(opts)
	if node.Detour != "" {
		t.Fatalf("input outbound options mutated: detour=%q", node.Detour)
	}
	if endpoint.Detour != "" {
		t.Fatalf("input endpoint options mutated: detour=%q", endpoint.Detour)
	}
	routedNode, ok := opts.Outbounds[1].Options.(*O.SOCKSOutboundOptions)
	if !ok || routedNode.Detour != warpSocksTag {
		t.Fatalf("node detour = %#v, want %q", opts.Outbounds[1].Options, warpSocksTag)
	}
	routedEndpoint, ok := opts.Endpoints[0].Options.(*O.WireGuardEndpointOptions)
	if !ok || routedEndpoint.Detour != warpSocksTag {
		t.Fatalf("endpoint detour = %#v, want %q", opts.Endpoints[0].Options, warpSocksTag)
	}
	direct, ok := opts.Outbounds[0].Options.(*O.DirectOutboundOptions)
	if !ok || direct.Detour != "" {
		t.Fatalf("direct outbound must stay direct, got %#v", opts.Outbounds[0].Options)
	}
	if len(opts.Outbounds) != 3 {
		t.Fatalf("outbounds = %d, want 3", len(opts.Outbounds))
	}
	warp, ok := opts.Outbounds[2].Options.(*O.SOCKSOutboundOptions)
	if !ok || opts.Outbounds[2].Tag != warpSocksTag || opts.Outbounds[2].Type != C.TypeSOCKS {
		t.Fatalf("missing warp socks outbound: %#v", opts.Outbounds[2])
	}
	if warp.Server != "127.0.0.1" || warp.ServerPort != 1080 || warp.Version != "5" {
		t.Fatalf("warp socks = %+v", warp.ServerOptions)
	}
}

func TestApplyWarpSocksNoEnvClearsStaleDetour(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "")
	stale := &O.SOCKSOutboundOptions{
		DialerOptions: O.DialerOptions{Detour: warpSocksTag},
	}
	opts := &O.Options{
		Outbounds: []O.Outbound{
			{Type: C.TypeSOCKS, Tag: "node", Options: stale},
			{Type: C.TypeSOCKS, Tag: warpSocksTag, Options: &O.SOCKSOutboundOptions{}},
		},
	}
	applyWarpSocks(opts)
	if len(opts.Outbounds) != 1 || opts.Outbounds[0].Tag != "node" {
		t.Fatalf("unexpected outbounds: %#v", opts.Outbounds)
	}
	node, ok := opts.Outbounds[0].Options.(*O.SOCKSOutboundOptions)
	if !ok || node.Detour != "" {
		t.Fatalf("stale detour not cleared: %#v", opts.Outbounds[0].Options)
	}
	if stale.Detour != warpSocksTag {
		t.Fatalf("input outbound options mutated: detour=%q", stale.Detour)
	}
}

func TestBuildOptionsWarpSocksSurvivesRoundTripAndDoesNotLeak(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "127.0.0.1:1080")
	cfg := testConfig(t)
	opts, _, err := buildOptions(BoxOptions{BasePath: t.TempDir(), Options: cfg.Options})
	if err != nil {
		t.Fatal(err)
	}
	hasWarp := false
	for _, o := range opts.Outbounds {
		if o.Tag == warpSocksTag {
			hasWarp = true
		}
		if o.Tag == "direct" || o.Tag == "block" || o.Tag == warpSocksTag {
			continue
		}
		wrapper, ok := o.Options.(O.DialerOptionsWrapper)
		if !ok {
			continue
		}
		if detour := wrapper.TakeDialerOptions().Detour; detour != warpSocksTag {
			t.Fatalf("outbound %q detour = %q, want %q", o.Tag, detour, warpSocksTag)
		}
	}
	if !hasWarp {
		t.Fatal("warp outbound missing after buildOptions")
	}
	for _, o := range cfg.Options.Outbounds {
		wrapper, ok := o.Options.(O.DialerOptionsWrapper)
		if !ok {
			continue
		}
		if detour := wrapper.TakeDialerOptions().Detour; detour == warpSocksTag {
			t.Fatalf("buildOptions leaked warp detour into input outbound %q", o.Tag)
		}
	}
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "")
	opts, _, err = buildOptions(BoxOptions{BasePath: t.TempDir(), Options: cfg.Options})
	if err != nil {
		t.Fatal(err)
	}
	for _, o := range opts.Outbounds {
		if o.Tag == warpSocksTag {
			t.Fatal("warp outbound present with WARP disabled")
		}
		wrapper, ok := o.Options.(O.DialerOptionsWrapper)
		if !ok {
			continue
		}
		if detour := wrapper.TakeDialerOptions().Detour; detour == warpSocksTag {
			t.Fatalf("stale warp detour on outbound %q with WARP disabled", o.Tag)
		}
	}
}

func TestAllowedServersAppliesAndClearsWarpDetourWithoutLeaking(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "127.0.0.1:1080")
	shared := &O.HTTPOutboundOptions{}
	list := servers.ServerList{Servers: []*servers.Server{{
		Tag:  "node",
		Type: C.TypeHTTP,
		Options: O.Outbound{
			Type:    C.TypeHTTP,
			Tag:     "node",
			Options: shared,
		},
	}}}
	routed := allowedServers(list)
	got, ok := routed.Outbounds()[0].Options.(*O.HTTPOutboundOptions)
	if !ok || got.Detour != warpSocksTag {
		t.Fatalf("server detour = %#v, want %q", routed.Outbounds()[0].Options, warpSocksTag)
	}
	if shared.Detour != "" {
		t.Fatalf("allowedServers leaked warp detour into stored server options: %q", shared.Detour)
	}
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "")
	stale := &O.HTTPOutboundOptions{DialerOptions: O.DialerOptions{Detour: warpSocksTag}}
	staleList := servers.ServerList{Servers: []*servers.Server{{
		Tag:  "node",
		Type: C.TypeHTTP,
		Options: O.Outbound{
			Type:    C.TypeHTTP,
			Tag:     "node",
			Options: stale,
		},
	}}}
	cleaned := allowedServers(staleList)
	got, ok = cleaned.Outbounds()[0].Options.(*O.HTTPOutboundOptions)
	if !ok || got.Detour != "" {
		t.Fatalf("stale server detour not cleared: %#v", cleaned.Outbounds()[0].Options)
	}
	if stale.Detour != warpSocksTag {
		t.Fatalf("allowedServers mutated stored server options: %q", stale.Detour)
	}
}
