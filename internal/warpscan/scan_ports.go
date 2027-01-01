package warpscan

import (
	"context"
	"net"
	"strconv"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/awgmode"
)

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
