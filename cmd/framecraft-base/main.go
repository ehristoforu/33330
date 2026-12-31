package main

import (
	"context"
	"fmt"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/baseengine"
	"github.com/framecraft/framecraft/internal/dnsfix"
	"github.com/framecraft/framecraft/internal/l3socks"
)

func main() {
	if len(os.Args) > 1 && os.Args[1] == "l3-socks" {
		os.Exit(l3socks.Main(os.Args[2:]))
	}
	cfg, err := baseengine.ParseConfig(os.Args[1:])
	if err != nil {
		fmt.Printf("[base] ошибка аргументов: %v\n", err)
		os.Exit(2)
	}
	dnsfix.Install(cfg.DNSServers)
	e := baseengine.NewEngine(cfg)
	for _, warning := range cfg.Warnings {
		fmt.Printf("[base] %s\n", warning)
	}
	fmt.Printf("[base] движок %s · групп %d\n", baseengine.Version, len(cfg.Groups))
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()
	closeSOCKS, err := e.StartSOCKS()
	if err != nil {
		fmt.Printf("[base] ошибка SOCKS: %v\n", err)
		os.Exit(1)
	}
	if cfg.TunSock != "" {
		tunFile, err := baseengine.ReceiveTUNFD(ctx, cfg.TunSock, 20*time.Second)
		if err != nil {
			fmt.Printf("[base] ошибка TUN-fd: %v\n", err)
			closeSOCKS()
			e.Stop()
			os.Exit(1)
		}
		if err := e.StartTUN(tunFile); err != nil {
			fmt.Printf("[base] ошибка TUN: %v\n", err)
			_ = tunFile.Close()
			closeSOCKS()
			e.Stop()
			os.Exit(1)
		}
	}
	go func() {
		ticker := time.NewTicker(500 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				fmt.Printf("STATS|%s\n", e.StatsJSON())
			}
		}
	}()
	select {
	case <-ctx.Done():
	case <-e.Done():
	}
	closeSOCKS()
	e.Stop()
}
