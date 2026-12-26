package awgmode

import (
	"context"
	"errors"
	"sync"
	"time"
)

type MultiProbeResult struct {
	Index   int
	Elapsed time.Duration
}

func ProbeMany(ctx context.Context, cfgs []Config, timeout time.Duration, concurrency int) (MultiProbeResult, error) {
	if len(cfgs) == 0 {
		return MultiProbeResult{Index: -1}, errors.New("no probe configs")
	}
	if timeout <= 0 {
		timeout = 2500 * time.Millisecond
	}
	if concurrency <= 0 {
		concurrency = 12
	}
	runCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	results := make(chan MultiProbeResult, 1)
	sem := make(chan struct{}, concurrency)
	var wg sync.WaitGroup
	for i := range cfgs {
		cfg := cfgs[i]
		index := i
		wg.Add(1)
		go func() {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
			case <-runCtx.Done():
				return
			}
			defer func() { <-sem }()
			if runCtx.Err() != nil {
				return
			}
			elapsed, err := Probe(runCtx, cfg, timeout)
			if err != nil {
				return
			}
			select {
			case results <- MultiProbeResult{Index: index, Elapsed: elapsed}:
				cancel()
			default:
				cancel()
			}
		}()
	}
	go func() {
		wg.Wait()
		close(results)
	}()
	select {
	case result, ok := <-results:
		if !ok {
			if ctx.Err() != nil {
				return MultiProbeResult{Index: -1}, ctx.Err()
			}
			return MultiProbeResult{Index: -1}, errors.New("no reachable server")
		}
		return result, nil
	case <-ctx.Done():
		return MultiProbeResult{Index: -1}, ctx.Err()
	}
}
