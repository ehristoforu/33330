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

	"github.com/framecraft/framecraft/internal/awgmode"
)

const (
	defaultTunnelJobs   = 10
	maxTunnelJobs       = 24
	hostsPerSubnet      = 5
	portSampleCount     = 12
	extendedSampleCount = 4
	i1WorkingThreshold  = 50
	defaultJunkMinFloor = 10
	defaultJunkSpanMin  = 20
)

var wgPoolsV4 = []string{
	"8.6.112.",
	"8.34.70.",
	"8.34.146.",
	"8.35.211.",
	"8.39.125.",
	"8.39.204.",
	"8.39.214.",
	"8.47.69.",
	"162.159.192.",
	"162.159.195.",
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

type Progress struct {
	Phase     string
	Profile   string
	Completed int
	Total     int
	Found     int
}

type Outcome struct {
	Results   []Result
	I1        string
	Profile   string
	JunkCount int
	JunkMin   int
	JunkMax   int
}

type Config struct {
	Candidates    []string       `json:"candidates"`
	Endpoints     []string       `json:"endpoints"`
	PrivateKey    string         `json:"privateKey"`
	PeerPublicKey string         `json:"peerPublicKey,omitempty"`
	Reserved      []int          `json:"reserved,omitempty"`
	TimeoutMs     int            `json:"timeoutMs"`
	Concurrency   int            `json:"concurrency"`
	Probes        int            `json:"probes"`
	JunkCount     int            `json:"junkCount"`
	JunkMin       int            `json:"junkMin"`
	JunkMax       int            `json:"junkMax"`
	Progress      func(Progress) `json:"-"`
}

type scanSettings struct {
	privateKey    []byte
	peerPublicKey []byte
	reserved      [3]byte
	timeout       time.Duration
	extendedWait  time.Duration
	jobs          int
	junkCount     int
	junkMin       int
	junkMax       int
	rng           *rand.Rand
	progress      *progressReporter
	bestResults   []Result
	selectedI1    string
	selectedName  string
}

type progressReporter struct {
	mu   sync.Mutex
	emit func(Progress)
}

func (p *progressReporter) report(phase string, profile string, completed int, total int, found int) {
	if p == nil || p.emit == nil {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.emit(Progress{Phase: phase, Profile: profile, Completed: completed, Total: total, Found: found})
}

func Scan(ctx context.Context, cfg Config) ([]Result, error) {
	outcome, err := ScanReport(ctx, cfg)
	if err != nil {
		return nil, err
	}
	return outcome.Results, nil
}

func ScanReport(ctx context.Context, cfg Config) (Outcome, error) {
	privateKey, err := decodeKey(cfg.PrivateKey, "privateKey")
	if err != nil {
		return Outcome{}, err
	}
	peerRaw := strings.TrimSpace(cfg.PeerPublicKey)
	if peerRaw == "" {
		peerRaw = defaultPeerPublicKey
	}
	peerPublicKey, err := decodeKey(peerRaw, "peerPublicKey")
	if err != nil {
		return Outcome{}, err
	}
	seed, err := randomUint32()
	if err != nil {
		seed = 1
	}
	rng := rand.New(rand.NewSource(int64(seed)))
	sc := &scanSettings{
		privateKey:    privateKey,
		peerPublicKey: peerPublicKey,
		reserved:      reservedBytes(cfg.Reserved),
		timeout:       time.Duration(clamp(cfg.TimeoutMs, 2000, 100, maxTimeoutMs)) * time.Millisecond,
		jobs:          clamp(cfg.Concurrency, defaultTunnelJobs, 1, maxTunnelJobs),
		rng:           rng,
		progress:      &progressReporter{emit: cfg.Progress},
	}
	sc.extendedWait = sc.timeout
	if sc.extendedWait > 1000*time.Millisecond {
		sc.extendedWait = 1000 * time.Millisecond
	}
	sc.junkCount, sc.junkMin, sc.junkMax = junkParameters(cfg, rng)
	explicit := uniqueCandidates(cfg.Candidates)
	if len(explicit) > 0 {
		results := scanExplicit(ctx, cfg, sc, explicit)
		return Outcome{
			Results:   results,
			JunkCount: sc.junkCount,
			JunkMin:   sc.junkMin,
			JunkMax:   sc.junkMax,
		}, nil
	}
	hosts := buildHosts(cfg.Endpoints, rng)
	if len(hosts) == 0 {
		return Outcome{}, errors.New("empty candidate list")
	}
	results := scanWarpscout(ctx, cfg, sc, hosts)
	return Outcome{
		Results:   results,
		I1:        sc.selectedI1,
		Profile:   sc.selectedName,
		JunkCount: sc.junkCount,
		JunkMin:   sc.junkMin,
		JunkMax:   sc.junkMax,
	}, nil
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
		maximum = minimum + defaultJunkSpanMin + rng.Intn(81)
	}
	maximum = clamp(maximum, minimum+defaultJunkSpanMin, minimum, 1400)
	return count, minimum, maximum
}

func buildHosts(endpoints []string, rng *rand.Rand) []string {
	seen := make(map[string]struct{})
	out := make([]string, 0, len(wgPoolsV4)*hostsPerSubnet+len(endpoints))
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
	for _, prefix := range wgPoolsV4 {
		bits := make([]int, 256)
		for i := range bits {
			bits[i] = i
		}
		rng.Shuffle(len(bits), func(i, j int) { bits[i], bits[j] = bits[j], bits[i] })
		for i := 0; i < hostsPerSubnet && i < len(bits); i++ {
			add(prefix + strconv.Itoa(bits[i]))
		}
	}
	for _, endpoint := range endpoints {
		host, _, ok := splitEndpoint(endpoint)
		if !ok {
			continue
		}
		if ip := net.ParseIP(host); ip != nil && ip.To4() != nil {
			add(host)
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

func discoverPort(ctx context.Context, sc *scanSettings, tunnels []*awgmode.ScanTunnel, hosts []string, ports []int, sampleCount int, profileName string, wait time.Duration) int {
	sample := sampleHosts(hosts, sampleCount, sc.rng)
	if len(sample) == 0 || len(ports) == 0 {
		return 0
	}
	type target struct {
		endpoint string
		port     int
	}
	targets := make([]target, 0, len(sample)*len(ports))
	for _, host := range sample {
		for _, port := range ports {
			targets = append(targets, target{
				endpoint: net.JoinHostPort(host, strconv.Itoa(port)),
				port:     port,
			})
		}
	}
	probeCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	sc.progress.report("ports", profileName, 0, len(targets), len(sc.bestResults))
	var mu sync.Mutex
	completed := 0
	winnerPort := 0
	runTunnelPool(tunnels, len(targets), func(tunnel *awgmode.ScanTunnel, index int) {
		if probeCtx.Err() != nil {
			return
		}
		target := targets[index]
		if _, ok := tunnel.Handshake(probeCtx, target.endpoint, wait); ok {
			mu.Lock()
			if winnerPort == 0 {
				winnerPort = target.port
				cancel()
			}
			mu.Unlock()
			return
		}
		if probeCtx.Err() != nil {
			return
		}
		mu.Lock()
		completed++
		done := completed
		mu.Unlock()
		sc.progress.report("ports", profileName, done, len(targets), len(sc.bestResults))
	})
	return winnerPort
}

func verifyHosts(ctx context.Context, sc *scanSettings, tunnels []*awgmode.ScanTunnel, hosts []string, port int, profileName string) []Result {
	targets := make([]string, 0, len(hosts))
	for _, host := range hosts {
		targets = append(targets, net.JoinHostPort(host, strconv.Itoa(port)))
	}
	sc.progress.report("verify", profileName, 0, len(targets), 0)
	results := make(chan Result, len(targets))
	var mu sync.Mutex
	completed := 0
	found := 0
	runTunnelPool(tunnels, len(targets), func(tunnel *awgmode.ScanTunnel, index int) {
		if ctx.Err() != nil {
			return
		}
		endpoint := targets[index]
		if elapsed, ok := tunnel.Handshake(ctx, endpoint, sc.timeout); ok {
			if result, valid := resultFromEndpoint(endpoint, elapsed); valid {
				results <- result
				mu.Lock()
				found++
				mu.Unlock()
			}
		}
		if ctx.Err() != nil {
			return
		}
		mu.Lock()
		completed++
		done := completed
		hits := found
		mu.Unlock()
		sc.progress.report("verify", profileName, done, len(targets), hits)
	})
	close(results)
	out := make([]Result, 0, len(targets))
	for result := range results {
		out = append(out, result)
	}
	sortResults(out)
	return out
}

func resultFromEndpoint(endpoint string, elapsed time.Duration) (Result, bool) {
	host, portRaw, err := net.SplitHostPort(endpoint)
	if err != nil {
		return Result{}, false
	}
	port, err := strconv.Atoi(portRaw)
	if err != nil || port < 1 || port > 65535 {
		return Result{}, false
	}
	rtt := elapsed.Milliseconds()
	if rtt < 1 {
		rtt = 1
	}
	return Result{
		Endpoint:    net.JoinHostPort(host, portRaw),
		Host:        host,
		Port:        port,
		AvgRttMs:    rtt,
		MinRttMs:    rtt,
		LossPercent: 0,
		Responses:   1,
		Probes:      1,
		Cookie:      false,
	}, true
}

func runTunnelPool(tunnels []*awgmode.ScanTunnel, n int, fn func(tunnel *awgmode.ScanTunnel, index int)) {
	if n <= 0 || len(tunnels) == 0 {
		return
	}
	workers := len(tunnels)
	if workers > n {
		workers = n
	}
	jobs := make(chan int)
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		tunnel := tunnels[i]
		wg.Add(1)
		go func(tunnel *awgmode.ScanTunnel) {
			defer wg.Done()
			for index := range jobs {
				fn(tunnel, index)
			}
		}(tunnel)
	}
	for i := 0; i < n; i++ {
		jobs <- i
	}
	close(jobs)
	wg.Wait()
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
	if count <= 0 || count >= len(hosts) {
		return append([]string(nil), hosts...)
	}
	indices := rng.Perm(len(hosts))[:count]
	out := make([]string, 0, count)
	for _, index := range indices {
		out = append(out, hosts[index])
	}
	return out
}

func scanExplicit(ctx context.Context, cfg Config, sc *scanSettings, candidates []string) []Result {
	timeout := time.Duration(clamp(cfg.TimeoutMs, 700, 100, maxTimeoutMs)) * time.Millisecond
	junkCount, junkMin, junkMax := sc.junkCount, sc.junkMin, sc.junkMax
	for _, profile := range defaultI1Profiles() {
		if ctx.Err() != nil {
			break
		}
		spec, err := profile.build()
		if err != nil {
			continue
		}
		i1 := specBytes(spec)
		results := make(chan Result, len(candidates))
		sem := make(chan struct{}, clamp(cfg.Concurrency, 64, 1, maxConcurrency))
		var wg sync.WaitGroup
		for _, endpoint := range candidates {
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
					timeout,
					clamp(cfg.Probes, 1, 1, maxProbes),
					i1,
					junkCount,
					junkMin,
					junkMax,
				); ok {
					results <- result
				}
			}(endpoint)
		}
		go func() {
			wg.Wait()
			close(results)
		}()
		out := make([]Result, 0, len(candidates))
		for result := range results {
			out = append(out, result)
		}
		if len(out) > 0 {
			sortResults(out)
			return out
		}
	}
	return []Result{}
}
