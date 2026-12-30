package main

import (
	"flag"
	"io"
	"os"
	"os/signal"
	"syscall"

	"github.com/framecraft/framecraft/internal/mozilla/daemon"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

func main() {
	dataDir := flag.String("data-dir", "", "directory holding Guardian config, accounts and cache")
	listen := flag.String("listen", "127.0.0.1:10810", "local SOCKS5/HTTP proxy listen address")
	apiAddr := flag.String("api", "", "local control API listen address")
	apiToken := flag.String("api-token", "", "token required in the X-Framecraft-Token header")
	verbose := flag.Bool("verbose", false, "enable verbose logging")
	flag.Parse()

	logx.SetOutput(os.Stdout)
	if *apiToken == "" {
		*apiToken = os.Getenv("FRAMECRAFT_MOZILLA_API_TOKEN")
	}

	d, err := daemon.New(*dataDir, *listen)
	if err != nil {
		logx.Error("starting Guardian daemon failed err=%s", logx.Err(err))
		os.Exit(1)
	}
	if *verbose {
		logx.Verbose.Store(true)
	}
	if err := d.Start(); err != nil {
		d.Close()
		logx.Error("starting Guardian proxy failed err=%s", logx.Err(err))
		os.Exit(1)
	}

	var api *daemon.APIServer
	if *apiAddr != "" {
		api, err = daemon.StartAPI(d, *apiAddr, *apiToken)
		if err != nil {
			d.Close()
			logx.Error("starting Guardian API failed err=%s", logx.Err(err))
			os.Exit(1)
		}
	}

	stdinClosed := make(chan struct{})
	go func() {
		_, _ = io.Copy(io.Discard, os.Stdin)
		close(stdinClosed)
	}()

	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGINT, syscall.SIGTERM)

	select {
	case <-signals:
	case <-stdinClosed:
	case <-d.Done():
	}

	signal.Stop(signals)
	if api != nil {
		api.Close()
	}
	d.Close()
}
