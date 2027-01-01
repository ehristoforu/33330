package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"strings"
	"sync"
	"time"
)

func emitResult(w io.Writer, mu *sync.Mutex, res checkResult) error {
	data, err := json.Marshal(res)
	if err != nil {
		return err
	}
	data = append(data, '\n')
	mu.Lock()
	defer mu.Unlock()
	_, err = w.Write(data)
	return err
}

func runChecks(parent context.Context, r io.Reader, w io.Writer, concurrency, timeoutSec int, check proxyCheckFunc) error {
	if concurrency < minConcurrency {
		concurrency = minConcurrency
	}
	if concurrency > maxConcurrency {
		concurrency = maxConcurrency
	}
	if timeoutSec < minTimeoutSec {
		timeoutSec = minTimeoutSec
	}
	if timeoutSec > maxTimeoutSec {
		timeoutSec = maxTimeoutSec
	}

	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 64*1024), maxLineBytes)

	var jobs []checkJob
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" {
			continue
		}
		if len(jobs) >= maxJobs {
			return fmt.Errorf("too many jobs, max %d", maxJobs)
		}
		var job checkJob
		if err := json.Unmarshal([]byte(line), &job); err != nil {
			return fmt.Errorf("invalid input line %d", len(jobs)+1)
		}
		jobs = append(jobs, job)
	}
	if err := scanner.Err(); err != nil {
		return fmt.Errorf("read input: %w", err)
	}
	if len(jobs) == 0 {
		return nil
	}
	if concurrency > len(jobs) {
		concurrency = len(jobs)
	}

	ctx, cancel := context.WithCancel(parent)
	defer cancel()

	var mu sync.Mutex
	var firstErr error
	setErr := func(err error) {
		mu.Lock()
		if firstErr == nil {
			firstErr = err
		}
		mu.Unlock()
	}

	work := make(chan checkJob, len(jobs))
	for _, job := range jobs {
		work <- job
	}
	close(work)

	var wg sync.WaitGroup
	for i := 0; i < concurrency; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for job := range work {
				if ctx.Err() != nil {
					return
				}
				if strings.TrimSpace(job.Server) == "" || job.Port < 1 || job.Port > 65535 || job.Secret == "" {
					if err := emitResult(w, &mu, checkResult{Index: job.Index, Error: invalidProxyReason}); err != nil {
						setErr(err)
						cancel()
					}
					continue
				}
				type checkOutcome struct {
					ping int64
					err  error
				}
				done := make(chan checkOutcome, 1)
				go func() {
					ping, err := check(ctx, job.Server, job.Port, job.Secret, timeoutSec)
					done <- checkOutcome{ping: ping, err: err}
				}()
				var ping int64
				var err error
				hardTimer := time.NewTimer(time.Duration(timeoutSec+8) * time.Second)
				select {
				case out := <-done:
					ping, err = out.ping, out.err
					hardTimer.Stop()
				case <-hardTimer.C:
					err = context.DeadlineExceeded
				case <-ctx.Done():
					err = ctx.Err()
					hardTimer.Stop()
				}
				res := checkResult{Index: job.Index}
				if err != nil {
					res.Error = sanitizeError(err, job.Secret)
				} else {
					res.OK = true
					res.Ping = ping
				}
				if writeErr := emitResult(w, &mu, res); writeErr != nil {
					setErr(writeErr)
					cancel()
					continue
				}
			}
		}()
	}

	wg.Wait()

	if firstErr != nil {
		return firstErr
	}
	if parent.Err() != nil {
		return parent.Err()
	}
	return nil
}
