package vpn

import (
	"testing"

	C "github.com/sagernet/sing-box/constant"
	O "github.com/sagernet/sing-box/option"
)

func TestApplyWarpSocksRoutesServerOutboundsAndEndpoints(t *testing.T) {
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
	if node.Detour != warpSocksTag {
		t.Fatalf("node detour = %q, want %q", node.Detour, warpSocksTag)
	}
	if endpoint.Detour != warpSocksTag {
		t.Fatalf("endpoint detour = %q, want %q", endpoint.Detour, warpSocksTag)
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

func TestApplyWarpSocksNoEnvIsNoop(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "")
	opts := &O.Options{
		Outbounds: []O.Outbound{
			{Type: C.TypeSOCKS, Tag: "node", Options: &O.SOCKSOutboundOptions{}},
		},
	}
	applyWarpSocks(opts)
	node := opts.Outbounds[0].Options.(*O.SOCKSOutboundOptions)
	if node.Detour != "" || len(opts.Outbounds) != 1 {
		t.Fatalf("unexpected mutation: %#v", opts.Outbounds)
	}
}

func TestBuildOptionsWarpSocksSurvivesRoundTrip(t *testing.T) {
	t.Setenv("FRAMECRAFT_WARP_SOCKS", "127.0.0.1:1080")
	cfg := testConfig(t)
	opts, _, err := buildOptions(BoxOptions{BasePath: t.TempDir(), Options: cfg.Options})
	if err != nil {
		t.Fatal(err)
	}
	var warp *O.Outbound
	for i := range opts.Outbounds {
		if opts.Outbounds[i].Tag == warpSocksTag {
			warp = &opts.Outbounds[i]
			break
		}
	}
	if warp == nil {
		tags := make([]string, 0, len(opts.Outbounds))
		for _, o := range opts.Outbounds {
			tags = append(tags, o.Tag)
		}
		t.Fatalf("warp outbound missing after buildOptions; tags=%v", tags)
	}
	socks, ok := warp.Options.(*O.SOCKSOutboundOptions)
	if !ok || socks.Server != "127.0.0.1" || socks.ServerPort != 1080 {
		t.Fatalf("unexpected warp options: %#v", warp.Options)
	}
	for _, o := range opts.Outbounds {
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
}
