package awgmode

import (
	"context"
	"time"
)

func raceEndpoints(parent context.Context, cfg Config, eps []string) string {
	if len(eps) <= 1 {
		return ""
	}
	batch := eps
	if len(batch) > 4 {
		batch = batch[:4]
	}
	ctx, cancel := context.WithCancel(parent)
	defer cancel()
	results := make(chan string, len(batch))
	for _, ep := range batch {
		ep := ep
		go func() {
			try := cfg
			try.Endpoint = ep
			try.Endpoints = nil
			if _, err := Probe(ctx, try, 2200*time.Millisecond); err == nil {
				select {
				case results <- ep:
				default:
				}
			}
		}()
	}
	select {
	case ep := <-results:
		return ep
	case <-time.After(2300 * time.Millisecond):
		return ""
	case <-parent.Done():
		return ""
	}
}

func reorderEndpoints(eps []string, winner string) []string {
	out := make([]string, 0, len(eps))
	out = append(out, winner)
	for _, ep := range eps {
		if ep != winner {
			out = append(out, ep)
		}
	}
	return out
}
