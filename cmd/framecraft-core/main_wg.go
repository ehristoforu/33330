package main

import (
	"context"
	"fmt"
	"log"
	"os"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/provider"
	"github.com/framecraft/framecraft/internal/tunnel"
	"github.com/framecraft/framecraft/internal/wgmode"
)

func runWGMode(ctx context.Context, p config.Profile, ch carrier.Channel) {
	deviceID := deviceIDOr(p.ID)
	fmt.Println("STAGE|auth|sending GETCONF")
	fetchCtx, cancel := context.WithTimeout(ctx, 90*time.Second)
	ini, first, err := wgmode.FetchConfig(fetchCtx, ch, deviceID, p.Server.Password)
	cancel()
	if err != nil {
		_ = ch.Close()
		fmt.Printf("ERR|connect: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("WGCONF|%s\n", wgmode.EncodeWGConf(ini))

	n := carrier.PlannedWorkers(p)
	relay, err := wgmode.NewRelay(ctx, "127.0.0.1:"+wgmode.LocalPort, n)
	if err != nil {
		_ = first.Close()
		fmt.Printf("ERR|relay: %v\n", err)
		os.Exit(1)
	}
	defer relay.Close()
	relay.Add(first)
	go addWGWorkers(ctx, p, deviceID, relay, n)

	if *tunSock != "" {
		f, err := wgmode.ReceiveFD(ctx, *tunSock, 60*time.Second)
		if err != nil {
			fmt.Printf("ERR|tunfd: %v\n", err)
			os.Exit(1)
		}
		if err := wgmode.RunDevice(ctx, relay, f, ini, log.Printf); err != nil && ctx.Err() == nil {
			fmt.Printf("ERR|run: %v\n", err)
			os.Exit(1)
		}
		return
	}
	<-ctx.Done()
}

func addWGWorkers(ctx context.Context, p config.Profile, deviceID string, relay *wgmode.Relay, n int) {
	opt := carrier.Options{Providers: provider.NewRegistry(), DeviceID: deviceID}
	for i := 1; i < n; i++ {
		if ctx.Err() != nil {
			return
		}
		time.Sleep(200 * time.Millisecond)
		c, err := carrier.DialWorker(ctx, p, opt)
		if err != nil {
			continue
		}
		conn, err := wgmode.AuthOnly(ctx, c, deviceID, p.Server.Password)
		if err != nil {
			_ = c.Close()
			continue
		}
		relay.Add(conn)
	}
}

func runDiagnostics(ctx context.Context, p config.Profile) {
	dCtx, cancel := context.WithTimeout(ctx, 25*time.Second)
	defer cancel()
	t0 := time.Now()
	fmt.Printf("DIAG|start|%s:%d|%s/%s\n", p.Server.Host, p.Server.Port, p.Carrier, p.Provider)
	ch, err := carrier.Dial(dCtx, p, carrier.Options{Providers: provider.NewRegistry(), DeviceID: p.ID})
	if err != nil {
		fmt.Printf("DIAG|carrier|FAIL|%dms|%v\n", time.Since(t0).Milliseconds(), err)
		os.Exit(1)
	}
	defer ch.Close()
	fmt.Printf("DIAG|carrier|OK|%dms|channel ready\n", time.Since(t0).Milliseconds())
	t1 := time.Now()
	if p.Mode == "wg" {
		ini, dtlsConn, err := wgmode.FetchConfig(dCtx, ch, deviceIDOr(p.ID), p.Server.Password)
		if err != nil {
			fmt.Printf("DIAG|auth|FAIL|%dms|%v\n", time.Since(t1).Milliseconds(), err)
			os.Exit(1)
		}
		dtlsConn.Close()
		cfg, err := wgmode.ParseWGConfig(ini)
		if err != nil {
			fmt.Printf("DIAG|auth|FAIL|%dms|%v\n", time.Since(t1).Milliseconds(), err)
			os.Exit(1)
		}
		fmt.Printf("DIAG|auth|OK|%dms|ip=%s mtu=%d (wg)\n", time.Since(t1).Milliseconds(), cfg.Address, cfg.MTU)
		fmt.Printf("DIAG|done|OK|%dms|tunnel verified\n", time.Since(t0).Milliseconds())
		return
	}
	client := tunnel.NewClient(p, deviceIDOr(p.ID))
	client.Channel = ch
	if err := client.Connect(dCtx); err != nil {
		fmt.Printf("DIAG|auth|FAIL|%dms|%v\n", time.Since(t1).Milliseconds(), err)
		os.Exit(1)
	}
	fmt.Printf("DIAG|auth|OK|%dms|ip=%s mtu=%d\n", time.Since(t1).Milliseconds(), client.Conf.IP, client.Conf.MTU)
	fmt.Printf("DIAG|done|OK|%dms|tunnel verified\n", time.Since(t0).Milliseconds())
}
