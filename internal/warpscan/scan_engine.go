package warpscan

import (
	"context"
	"errors"
	"math/rand"
	"net"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	primarySampleCount   = 16
	extendedSampleCount  = 3
	hostsPerSubnet       = 4
	maxVerifyTargets     = 420
	defaultJunkMinFloor  = 10
	defaultJunkSpanFloor = 20
)

var warpHostSubnets = []string{
	"8.6.112.",
	"8.34.70.",
	"8.34.146.",
	"8.35.211.",
	"8.39.125.",
	"8.39.204.",
	"8.39.214.",
	"8.47.69.",
	"162.159.192.",
	"162.159.193.",
	"162.159.195.",
	"162.159.204.",
	"188.114.96.",
	"188.114.97.",
	"188.114.98.",
	"188.114.99.",
}

var primaryWarpPorts = []int{2408, 500, 1701, 4500}

var extendedWarpPorts = []int{
	854, 859, 864, 878, 880, 890, 891, 894, 903, 908,
	928, 934, 939, 942, 943, 945, 946, 955, 968, 987,
	988, 1002, 1010, 1014, 1018, 1070, 1074, 1180, 1387, 1843,
	2371, 2506, 3138, 3476, 3581, 3854, 4177, 4198, 4233, 5279,
	5956, 7103, 7152, 7156, 7281, 7559, 8319, 8742, 8854, 8886,
}

var warpStaticHosts = []string{"8.39.125.125", "8.6.112.112"}

type scanContext struct {
	privateKey    []byte
	peerPublicKey []byte
	reserved      [3]byte
	timeout       time.Duration
	concurrency   int
	probes        int
	junkCount     int
	junkMin       int
	junkMax       int
	rng           *rand.Rand
}

func Scan(ctx context.Context, cfg Config) ([]Result, error) {
	privateKey, err := decodeKey(cfg.PrivateKey, "privateKey")
	if err != nil {
		return nil, err
	}
	peerRaw := strings.TrimSpace(cfg.PeerPublicKey)
	if peerRaw == "" {
		peerRaw = defaultPeerPublicKey
	}
	peerPublicKey, err := decodeKey(peerRaw, "peerPublicKey")
	if err != nil {
		return nil, err
	}
	seed, err := randomUint32()
	if err != nil {
		seed = 1
	}
	sc := &scanContext{
		privateKey:    privateKey,
		peerPublicKey: peerPublicKey,
		reserved:      reservedBytes(cfg.Reserved),
		timeout:       time.Duration(clamp(cfg.TimeoutMs, defaultTimeoutMs, 100, maxTimeoutMs)) * time.Millisecond,
		concurrency:   clamp(cfg.Concurrency, 64, 1, maxConcurrency),
		probes:        clamp(cfg.Probes, 1, 1, maxProbes),
		rng:           rand.New(rand.NewSource(int64(seed))),
	}
	sc.junkCount, sc.junkMin, sc.junkMax = junkParameters(cfg, sc.rng)
	explicit := uniqueCandidates(cfg.Candidates)
	if len(explicit) > 0 {
		return scanExplicit(ctx, sc, explicit), nil
	}
	seeds := uniqueCandidates(cfg.Endpoints)
	if len(seeds) == 0 {
		return nil, errors.New("empty candidate list")
	}
	hosts := buildHosts(seeds, sc.rng)
	if len(hosts) == 0 {
		return nil, errors.New("empty candidate list")
	}
	return scanWarpscout(ctx, sc, hosts, validEndpoints(seeds)), nil
}

func reservedBytes(raw []int) [3]byte {
	var out [3]byte
	for i := 0; i < len(raw) && i < 3; i++ {
		if raw[i] < 0 || raw[i] > 255 {
			continue
		}
		out[i] = byte(raw[i])
	}
	return out
}

func junkParameters(cfg Config, rng *rand.Rand) (int, int, int) {
	count := cfg.JunkCount
	if count <= 0 {
		count = 4 + rng.Intn(3)
	}
	count = clamp(count, 4, 0, 32)
	minimum := cfg.JunkMin
	if minimum <= 0 {
		minimum = defaultJunkMinFloor + rng.Intn(41)
	}
	minimum = clamp(minimum, defaultJunkMinFloor, 0, 1200)
	maximum := cfg.JunkMax
	if maximum <= 0 {
		maximum = minimum + defaultJunkSpanFloor + rng.Intn(81)
	}
	maximum = clamp(maximum, minimum+defaultJunkSpanFloor, minimum, 1400)
	return count, minimum, maximum
}

func buildHosts(endpoints []string, rng *rand.Rand) []string {
	seen := make(map[string]struct{})
	out := make([]string, 0, len(warpHostSubnets)*hostsPerSubnet+len(warpStaticHosts))
	add := func(host string) {
		if host == "" {
			return
		}
		if _, exists := seen[host]; exists {
			return
		}
		seen[host] = struct{}{}
		out = append(out, host)
	}
	for _, endpoint := range endpoints {
		host, _, ok := splitEndpoint(endpoint)
		if ok {
			add(host)
		}
	}
	for _, host := range warpStaticHosts {
		add(host)
	}
	for _, prefix := range warpHostSubnets {
		used := make(map[int]struct{}, hostsPerSubnet)
		for len(used) < hostsPerSubnet {
			octet := 1 + rng.Intn(254)
			if _, exists := used[octet]; exists {
				continue
			}
			used[octet] = struct{}{}
			add(prefix + strconv.Itoa(octet))
		}
	}
	return out
}

func splitEndpoint(raw string) (string, int, bool) {
	endpoint := strings.TrimSpace(raw)
	if endpoint == "" || strings.ContainsAny(endpoint, " \t\r\n") {
		return "", 0, false
	}
	host, portRaw, err := net.SplitHostPort(endpoint)
	if err != nil {
		return "", 0, false
	}
	port, err := strconv.Atoi(portRaw)
	if err != nil || port < 1 || port > 65535 {
		return "", 0, false
	}
	host = strings.TrimSpace(host)
	if host == "" {
		return "", 0, false
	}
	return host, port, true
}

func validEndpoints(raw []string) []string {
	out := make([]string, 0, len(raw))
	for _, item := range raw {
		host, port, ok := splitEndpoint(item)
		if !ok {
			continue
		}
		out = append(out, net.JoinHostPort(host, strconv.Itoa(port)))
	}
	return out
}

func scanExplicit(ctx context.Context, sc *scanContext, candidates []string) []Result {
	for _, profile := range defaultI1Profiles() {
		if ctx.Err() != nil {
			break
		}
		i1, err := profile.build()
		if err != nil {
			continue
		}
		results := probeTargets(ctx, sc, candidates, i1, sc.probes)
		if len(results) > 0 {
			return results
		}
	}
	return []Result{}
}

func scanWarpscout(ctx context.Context, sc *scanContext, hosts []string, seeds []string) []Result {
	profiles := defaultI1Profiles()
	for _, profile := range profiles {
		if ctx.Err() != nil {
			return []Result{}
		}
		i1, err := profile.build()
		if err != nil {
			continue
		}
		ports := discoverPorts(ctx, sc, hosts, primaryWarpPorts, primarySampleCount, i1)
		if len(ports) == 0 {
			continue
		}
		results := verifyHosts(ctx, sc, hosts, ports, seeds, i1)
		if len(results) > 0 {
			return results
		}
	}
	for _, profile := range profiles {
		if ctx.Err() != nil {
			return []Result{}
		}
		i1, err := profile.build()
		if err != nil {
			continue
		}
		ports := discoverPorts(ctx, sc, hosts, extendedWarpPorts, extendedSampleCount, i1)
		if len(ports) == 0 {
			continue
		}
		results := verifyHosts(ctx, sc, hosts, ports, seeds, i1)
		if len(results) > 0 {
			return results
		}
	}
	return []Result{}
}

func discoverPorts(ctx context.Context, sc *scanContext, hosts []string, ports []int, sampleCount int, i1 []byte) []int {
	sample := sampleHosts(hosts, sampleCount, sc.rng)
	if len(sample) == 0 || len(ports) == 0 {
		return nil
	}
	type portTarget struct {
		endpoint string
		port     int
	}
	targets := make([]portTarget, 0, len(sample)*len(ports))
	for _, host := range sample {
		for _, port := range ports {
			targets = append(targets, portTarget{
				endpoint: net.JoinHostPort(host, strconv.Itoa(port)),
				port:     port,
			})
		}
	}
	hits := make(chan int, len(targets))
	sem := make(chan struct{}, sc.concurrency)
	var wg sync.WaitGroup
	for _, target := range targets {
		wg.Add(1)
		go func(item portTarget) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
			case <-ctx.Done():
				return
			}
			defer func() { <-sem }()
			if _, ok := probeEndpoint(
				ctx,
				item.endpoint,
				sc.privateKey,
				sc.peerPublicKey,
				sc.reserved,
				sc.timeout,
				1,
				i1,
				sc.junkCount,
				sc.junkMin,
				sc.junkMax,
			); ok {
				hits <- item.port
			}
		}(target)
	}
	go func() {
		wg.Wait()
		close(hits)
	}()
	found := make(map[int]bool)
	for port := range hits {
		found[port] = true
	}
	if len(found) == 0 {
		return nil
	}
	open := make([]int, 0, len(found))
	for _, port := range ports {
		if found[port] {
			open = append(open, port)
		}
	}
	return open
}

func verifyHosts(ctx context.Context, sc *scanContext, hosts []string, ports []int, seeds []string, i1 []byte) []Result {
	seen := make(map[string]struct{})
	targets := make([]string, 0, len(hosts)*len(ports)+len(seeds))
	add := func(endpoint string) {
		if endpoint == "" {
			return
		}
		if _, exists := seen[endpoint]; exists {
			return
		}
		if len(targets) >= maxVerifyTargets {
			return
		}
		seen[endpoint] = struct{}{}
		targets = append(targets, endpoint)
	}
	for _, host := range hosts {
		for _, port := range ports {
			add(net.JoinHostPort(host, strconv.Itoa(port)))
		}
	}
	for _, seed := range seeds {
		add(seed)
	}
	return probeTargets(ctx, sc, targets, i1, sc.probes)
}

func probeTargets(ctx context.Context, sc *scanContext, targets []string, i1 []byte, probes int) []Result {
	if len(targets) == 0 {
		return []Result{}
	}
	results := make(chan Result, len(targets))
	sem := make(chan struct{}, sc.concurrency)
	var wg sync.WaitGroup
	for _, endpoint := range targets {
		wg.Add(1)
		go func(item string) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
			case <-ctx.Done():
				return
			}
			defer func() { <-sem }()
			if result, ok := probeEndpoint(
				ctx,
				item,
				sc.privateKey,
				sc.peerPublicKey,
				sc.reserved,
				sc.timeout,
				probes,
				i1,
				sc.junkCount,
				sc.junkMin,
				sc.junkMax,
			); ok {
				results <- result
			}
		}(endpoint)
	}
	go func() {
		wg.Wait()
		close(results)
	}()
	out := make([]Result, 0, len(targets))
	for result := range results {
		out = append(out, result)
	}
	sortResults(out)
	return out
}

func sortResults(results []Result) {
	sort.Slice(results, func(i, j int) bool {
		if results[i].LossPercent != results[j].LossPercent {
			return results[i].LossPercent < results[j].LossPercent
		}
		if results[i].AvgRttMs != results[j].AvgRttMs {
			return results[i].AvgRttMs < results[j].AvgRttMs
		}
		return results[i].Endpoint < results[j].Endpoint
	})
}

func sampleHosts(hosts []string, count int, rng *rand.Rand) []string {
	if len(hosts) <= count {
		return append([]string(nil), hosts...)
	}
	indices := rng.Perm(len(hosts))[:count]
	out := make([]string, 0, count)
	for _, index := range indices {
		out = append(out, hosts[index])
	}
	return out
}
