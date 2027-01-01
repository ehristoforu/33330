package config

import (
	"fmt"
	"net/netip"
	"slices"
	"strings"
)

// warpWays are the names network.warp_way takes (evasion.Tunnels' names; a
// build without one ignores it).
var warpWays = []string{"sni", "plain", "fragment", "fragment-fine"}

// WarpScans are the WARP engine's search modes network.warp_scan takes
// (aether's --scan): the first gateway that answers; the fastest of a few;
// whole ranges; only gateways measured to carry a tunnel; a real request
// through each.
var WarpScans = []string{"turbo", "balanced", "thorough", "verified", "ironclad"}

// WarpFingerprints are the TLS fingerprints network.warp_fingerprint
// takes besides the engine's own (warp.Fingerprints sets them).
var WarpFingerprints = []string{"chrome", "firefox"}

// WarpNoizes are the engine's noise profiles network.warp_noize takes
// (aether's --noize).
var WarpNoizes = []string{"off", "light", "firewall", "balanced", "gfw", "aggressive"}

// validateWarp checks the WARP engine's settings made by hand.
func validateWarp(n Network) error {
	if sni := strings.TrimSpace(n.WarpSNI); sni != "" && !HostName(sni) {
		return fmt.Errorf("network.warp_sni: %q is not a host name such as chatgpt.com", n.WarpSNI)
	}
	switch n.WarpIP {
	case "", "v4", "v6", "both":
	default:
		return fmt.Errorf("network.warp_ip: %q is not v4, v6, or both", n.WarpIP)
	}
	if e := strings.TrimSpace(n.WarpEndpoint); e != "" {
		if _, err := netip.ParseAddrPort(e); err != nil {
			return fmt.Errorf("network.warp_endpoint: %q is not an IP and port such as 162.159.198.1:443", n.WarpEndpoint)
		}
	}
	if n.WarpWay != "" && !slices.Contains(warpWays, n.WarpWay) {
		return fmt.Errorf("network.warp_way: %q is not one of %s", n.WarpWay, strings.Join(warpWays, ", "))
	}
	if n.WarpScan != "" && !slices.Contains(WarpScans, n.WarpScan) {
		return fmt.Errorf("network.warp_scan: %q is not one of %s", n.WarpScan, strings.Join(WarpScans, ", "))
	}
	if n.WarpMTU != 0 && (n.WarpMTU < 576 || n.WarpMTU > 1500) {
		return fmt.Errorf("network.warp_mtu: %d is not from 576 to 1500", n.WarpMTU)
	}
	if n.WarpTransport != "" && n.WarpTransport != "h3" {
		return fmt.Errorf("network.warp_transport: %q is not h3 (or empty for HTTP/2)", n.WarpTransport)
	}
	if n.WarpNoize != "" && !slices.Contains(WarpNoizes, n.WarpNoize) {
		return fmt.Errorf("network.warp_noize: %q is not one of %s", n.WarpNoize, strings.Join(WarpNoizes, ", "))
	}
	if n.WarpFingerprint != "" && !slices.Contains(WarpFingerprints, n.WarpFingerprint) {
		return fmt.Errorf("network.warp_fingerprint: %q is not one of %s", n.WarpFingerprint, strings.Join(WarpFingerprints, ", "))
	}
	return nil
}

// HostName reports whether s is a DNS name of two labels at least, letters,
// digits, and hyphens.
func HostName(s string) bool {
	if len(s) > 253 || !strings.Contains(s, ".") {
		return false
	}
	for _, label := range strings.Split(s, ".") {
		if label == "" || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return false
		}
		for _, r := range label {
			if !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '-') {
				return false
			}
		}
	}
	return true
}
