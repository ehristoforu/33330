package warpscan

import (
	"context"
	"errors"
	"strings"

	"github.com/framecraft/framecraft/internal/awgmode"
)

func scanWarpscout(ctx context.Context, cfg Config, sc *scanSettings, hosts []string) []Result {
	profiles := defaultI1Profiles()
	var best []Result
	for _, profile := range profiles {
		if ctx.Err() != nil {
			break
		}
		spec, err := profile.build()
		if err != nil {
			continue
		}
		sc.progress.report("mask", profile.name, 0, 0, len(best))
		tunnels, err := createTunnels(cfg, sc, spec)
		if err != nil {
			continue
		}
		results := runProfile(ctx, sc, tunnels, hosts, profile.name)
		closeTunnels(tunnels)
		if len(results) > len(best) {
			best = results
			sc.bestResults = best
			sc.selectedI1 = spec
			sc.selectedName = profile.name
		}
		if len(results) > 0 && len(results)*100/len(hosts) >= i1WorkingThreshold {
			sc.selectedI1 = spec
			sc.selectedName = profile.name
			return results
		}
	}
	if best == nil {
		return []Result{}
	}
	return best
}

func runProfile(ctx context.Context, sc *scanSettings, tunnels []*awgmode.ScanTunnel, hosts []string, profileName string) []Result {
	port := discoverPort(ctx, sc, tunnels, hosts, primaryWarpPorts, portSampleCount, profileName, sc.timeout)
	if port == 0 {
		port = discoverPort(ctx, sc, tunnels, hosts, extendedWarpPorts, extendedSampleCount, profileName, sc.extendedWait)
	}
	if port == 0 {
		return nil
	}
	return verifyHosts(ctx, sc, tunnels, hosts, port, profileName)
}

func createTunnels(cfg Config, sc *scanSettings, spec string) ([]*awgmode.ScanTunnel, error) {
	peer := strings.TrimSpace(cfg.PeerPublicKey)
	if peer == "" {
		peer = defaultPeerPublicKey
	}
	base := awgmode.Config{
		Endpoint:      "127.0.0.1:1",
		PrivateKey:    strings.TrimSpace(cfg.PrivateKey),
		PeerPublicKey: peer,
		Reserved:      cfg.Reserved,
		AwgStealth:    false,
		Awg: awgmode.AwgParams{
			Jc:   sc.junkCount,
			Jmin: sc.junkMin,
			Jmax: sc.junkMax,
			H1:   1,
			H2:   2,
			H3:   3,
			H4:   4,
			I1:   spec,
		},
	}
	tunnels := make([]*awgmode.ScanTunnel, 0, sc.jobs)
	for len(tunnels) < sc.jobs {
		tunnel, err := awgmode.NewScanTunnel(base)
		if err != nil {
			break
		}
		tunnels = append(tunnels, tunnel)
	}
	if len(tunnels) == 0 {
		return nil, errors.New("no scan tunnels available")
	}
	return tunnels, nil
}

func closeTunnels(tunnels []*awgmode.ScanTunnel) {
	for _, tunnel := range tunnels {
		tunnel.Close()
	}
}
