package warpscan

import (
	"context"
	"sync"
	"time"
)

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
