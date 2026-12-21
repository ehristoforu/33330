package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/awgmode"
	"github.com/framecraft/framecraft/internal/wgmode"
)

func main() {
	action := flag.String("action", "", "enroll-warp | run-direct | validate")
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
		fmt.Printf("LOG|%s\n", fmt.Sprintf(format, args...))
	}
	fd, err := wgmode.ReceiveFD(ctx, tunSock, 60*time.Second)
	if err != nil {
		return err
	}
	defer fd.Close()
	return awgmode.RunDevice(ctx, fd, cfg, logf)
}
