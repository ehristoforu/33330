package baseengine

import (
	"net/netip"
	"testing"
)

func TestStaticWarpSplitUDPClassifiers(t *testing.T) {
	stun := []byte{
		0x00, 0x01, 0x00, 0x08, 0x21, 0x12, 0xA4, 0x42,
		0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
		0x80, 0x22, 0x00, 0x04, 'F', 'C', 'R', 'A',
	}
	discord := make([]byte, 74)
	discord[0], discord[1], discord[2], discord[3] = 0, 1, 0, 0x46
	cases := []struct {
		ip   string
		port int
		body []byte
		want bool
	}{
		{"149.154.167.50", 443, nil, true},
		{"91.108.4.10", 80, nil, true},
		{"149.154.167.99", 443, nil, false},
		{"2001:b28:f23c::1", 443, nil, true},
		{"2a0a:f280::10", 443, nil, true},
		{"8.8.8.8", 3478, nil, true},
		{"8.8.8.8", 443, stun, true},
		{"8.8.8.8", 19305, nil, true},
		{"66.22.195.1", 40000, nil, true},
		{"8.8.8.8", 40000, discord, true},
		{"8.8.8.8", 53, stun, false},
		{"192.168.1.1", 3478, nil, false},
		{"100.64.1.1", 3478, nil, false},
		{"8.8.8.8", 443, []byte{4, 0, 0, 0, 0, 0, 0, 0}, false},
	}
	for _, tc := range cases {
		ip := netip.MustParseAddr(tc.ip)
		if got := isStaticWarpSplitUDP(ip, tc.port, tc.body); got != tc.want {
			t.Fatalf("isStaticWarpSplitUDP(%s:%d) = %v, want %v", tc.ip, tc.port, got, tc.want)
		}
	}
}

func TestWarpSplitYoutubeRouting(t *testing.T) {
	r := &warpRouter{
		defaultSplit: append([]string(nil), defaultWarpSplitSuffixes...),
		youtube:      true,
	}
	if got := r.routeHost("rr1---sn-abc.googlevideo.com"); got != routeWarp {
		t.Fatalf("youtube host should route via WARP, got %v", got)
	}
	if got := r.routeHost("www.youtube.com"); got != routeWarp {
		t.Fatalf("youtube.com should route via WARP, got %v", got)
	}
	if got := r.routeHost("vk.com"); got != routeNone {
		t.Fatalf("ru domestic domain must stay off WARP split, got %v", got)
	}
	r.youtube = false
	if got := r.routeHost("www.youtube.com"); got != routeNone {
		t.Fatalf("youtube without flag should not be forced to WARP, got %v", got)
	}
	if got := r.routeHost("discord.com"); got != routeWarp {
		t.Fatalf("default split domain must route WARP, got %v", got)
	}
}
