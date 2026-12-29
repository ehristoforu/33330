package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/awgmode"
	"github.com/framecraft/framecraft/internal/leap"
	"github.com/framecraft/framecraft/internal/warpscan"
	"github.com/framecraft/framecraft/internal/wgmode"
)

func main() {
	action := flag.String("action", "", "enroll-warp | run-direct | validate | probe-awg | probe-many | scan-warp | obfs4-proxy")
	configPath := flag.String("config", "", "path to json config")
	tunSock := flag.String("tun-sock", "", "abstract unix socket for tun fd")
	timeoutMs := flag.Int("timeout-ms", 4200, "probe timeout")
	flag.Parse()
	var err error
	switch *action {
	case "enroll-warp":
		err = mainEnroll()
	case "run-direct":
		err = runDirect(*configPath, *tunSock)
	case "validate":
		_, err = loadConfig(*configPath)
	case "probe-awg":
		err = runProbe(*configPath, *timeoutMs)
	case "probe-many":
		err = runProbeMany(*configPath, *timeoutMs)
	case "scan-warp":
		err = runScan(*configPath)
	case "obfs4-proxy":
		err = runObfs4Proxy(*configPath)
	default:
		err = fmt.Errorf("unknown action %q", *action)
	}
	if err != nil {
		out, _ := json.Marshal(warpIdentity{OK: false, Error: err.Error()})
		fmt.Fprintln(os.Stderr, string(out))
		os.Exit(1)
	}
}

func loadConfig(path string) (awgmode.Config, error) {
	var raw []byte
	var err error
	if path != "" {
		raw, err = os.ReadFile(path)
	} else {
		raw, err = io.ReadAll(io.LimitReader(os.Stdin, 256*1024))
	}
	if err != nil {
		return awgmode.Config{}, err
	}
	return awgmode.ParseConfig(raw)
}

type probeResult struct {
	OK       bool   `json:"ok"`
	RTTMs    int64  `json:"rttMs"`
	Endpoint string `json:"endpoint,omitempty"`
	Index    int    `json:"index"`
	Error    string `json:"error,omitempty"`
}

func runProbe(configPath string, timeoutMs int) error {
	cfg, err := loadConfig(configPath)
	if err != nil {
		return err
	}
	if timeoutMs <= 0 {
		timeoutMs = 4200
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	elapsed, err := awgmode.Probe(ctx, cfg, time.Duration(timeoutMs)*time.Millisecond)
	if err != nil {
		return err
	}
	out, err := json.Marshal(probeResult{OK: true, RTTMs: elapsed.Milliseconds(), Endpoint: cfg.Endpoint})
	if err != nil {
		return err
	}
	fmt.Println(string(out))
	return nil
}

func runProbeMany(configPath string, fallbackTimeoutMs int) error {
	if configPath == "" {
		return fmt.Errorf("config required")
	}
	raw, err := os.ReadFile(configPath)
	if err != nil {
		return err
	}
	var request struct {
		Configs     []json.RawMessage `json:"configs"`
		TimeoutMs   int               `json:"timeoutMs"`
		Concurrency int               `json:"concurrency"`
	}
	if err := json.Unmarshal(raw, &request); err != nil {
		return fmt.Errorf("probe-many config: %w", err)
	}
	cfgs := make([]awgmode.Config, 0, len(request.Configs))
	for _, item := range request.Configs {
		cfg, parseErr := awgmode.ParseConfig(item)
		if parseErr != nil {
			cfgs = append(cfgs, awgmode.Config{})
			continue
		}
		cfgs = append(cfgs, cfg)
	}
	timeoutMs := request.TimeoutMs
	if timeoutMs <= 0 {
		timeoutMs = fallbackTimeoutMs
	}
	if timeoutMs <= 0 {
		timeoutMs = 2500
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	result, err := awgmode.ProbeMany(ctx, cfgs, time.Duration(timeoutMs)*time.Millisecond, request.Concurrency)
	if err != nil {
		return err
	}
	endpoint := ""
	if result.Index >= 0 && result.Index < len(cfgs) {
		endpoint = cfgs[result.Index].Endpoint
	}
	out, err := json.Marshal(probeResult{
		OK:       true,
		RTTMs:    result.Elapsed.Milliseconds(),
		Endpoint: endpoint,
		Index:    result.Index,
	})
	if err != nil {
		return err
	}
	fmt.Println(string(out))
	return nil
}

type scanOutput struct {
	OK        bool              `json:"ok"`
	Results   []warpscan.Result `json:"results"`
	I1        string            `json:"i1,omitempty"`
	Profile   string            `json:"profile,omitempty"`
	JunkCount int               `json:"junkCount,omitempty"`
	JunkMin   int               `json:"junkMin,omitempty"`
	JunkMax   int               `json:"junkMax,omitempty"`
	Error     string            `json:"error,omitempty"`
}

type scanProgress struct {
	Type      string `json:"type"`
	Phase     string `json:"phase"`
	Profile   string `json:"profile,omitempty"`
	Completed int    `json:"completed"`
	Total     int    `json:"total"`
	Found     int    `json:"found"`
}

func runScan(configPath string) error {
	if configPath == "" {
		return fmt.Errorf("config required")
	}
	raw, err := os.ReadFile(configPath)
	if err != nil {
		return err
	}
	var cfg warpscan.Config
	if err := json.Unmarshal(raw, &cfg); err != nil {
		return fmt.Errorf("scan-warp config: %w", err)
	}
	sigCtx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	ctx, cancel := context.WithTimeout(sigCtx, 40*time.Second)
	defer cancel()
	cfg.Progress = func(progress warpscan.Progress) {
		line, marshalErr := json.Marshal(scanProgress{
			Type:      "progress",
			Phase:     progress.Phase,
			Profile:   progress.Profile,
			Completed: progress.Completed,
			Total:     progress.Total,
			Found:     progress.Found,
		})
		if marshalErr == nil {
			fmt.Println(string(line))
		}
	}
	outcome, err := warpscan.ScanReport(ctx, cfg)
	if err != nil {
		return err
	}
	results := outcome.Results
	if results == nil {
		results = []warpscan.Result{}
	}
	out, err := json.Marshal(scanOutput{
		OK:        true,
		Results:   results,
		I1:        outcome.I1,
		Profile:   outcome.Profile,
		JunkCount: outcome.JunkCount,
		JunkMin:   outcome.JunkMin,
		JunkMax:   outcome.JunkMax,
	})
	if err != nil {
		return err
	}
	fmt.Println(string(out))
	return nil
}

func runDirect(configPath, tunSock string) error {
	cfg, err := loadConfig(configPath)
	if err != nil {
		return err
	}
	if tunSock == "" {
		return fmt.Errorf("tun-sock required")
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	logf := func(format string, args ...any) {
		fmt.Printf("%s\n", fmt.Sprintf(format, args...))
	}
	fd, err := wgmode.ReceiveFD(ctx, tunSock, 60*time.Second)
	if err != nil {
		return err
	}
	defer fd.Close()
	return awgmode.RunDevice(ctx, fd, cfg, logf)
}

func runObfs4Proxy(configPath string) error {
	if configPath == "" {
		return fmt.Errorf("config required")
	}
	raw, err := os.ReadFile(configPath)
	if err != nil {
		return err
	}
	var cfg leap.Obfs4Config
	if err := json.Unmarshal(raw, &cfg); err != nil {
		return fmt.Errorf("obfs4 config: %w", err)
	}
	if err := cfg.Validate(); err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	var readyOnce sync.Once
	return leap.RunObfs4Proxy(ctx, cfg, func(format string, args ...any) {
		line := fmt.Sprintf(format, args...)
		fmt.Fprintln(os.Stderr, line)
		if !strings.Contains(line, "RUNNING") || !strings.Contains(line, "Update state") {
			return
		}
		readyOnce.Do(func() {
			out, err := json.Marshal(struct {
				OK   bool   `json:"ok"`
				Addr string `json:"addr"`
			}{OK: true, Addr: cfg.Listen})
			if err == nil {
				fmt.Println(string(out))
			}
		})
	})
}
