package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"

	"github.com/mbm110/msn-guard/lanternbridge"
)

type controlRequest struct {
	Method string          `json:"method"`
	Path   string          `json:"path"`
	Token  string          `json:"token"`
	Body   json.RawMessage `json:"body,omitempty"`
}

type controlResponse struct {
	OK     bool   `json:"ok"`
	Status string `json:"status,omitempty"`
	Error  string `json:"error,omitempty"`
	Tx     int64  `json:"tx,omitempty"`
	Rx     int64  `json:"rx,omitempty"`
	// Data carries endpoint-specific payloads (e.g. the server list) as JSON.
	Data json.RawMessage `json:"data,omitempty"`
}

func main() {
	if err := run(); err != nil {
		log.Printf("lantern sidecar stopped: %v", err)
		os.Exit(1)
	}
}

func run() error {
	dataDir := flag.String("data-dir", "", "private Radiance data directory")
	logDir := flag.String("log-dir", "", "private Radiance log directory")
	socksAddress := flag.String("socks-address", "127.0.0.1:1831", "loopback mixed SOCKS/HTTP listener")
	controlSocket := flag.String("control-socket", "127.0.0.1:1832", "app-private loopback control endpoint")
	controlToken := flag.String("control-token", "", "random per-process bearer token")
	// The device locale, forwarded by the service. Empty falls back to
	// Radiance's own detection exactly like the reference app.
	locale := flag.String("locale", "", "device locale, e.g. fa-IR; drives Radiance's DNS choice")
	flag.Parse()

	if *dataDir == "" || *logDir == "" || *controlSocket == "" || *controlToken == "" {
		return errors.New("data-dir, log-dir, control-socket and control-token are required")
	}
	if !isLoopbackAddress(*socksAddress) {
		return errors.New("Lantern SOCKS listener must bind to loopback only")
	}
	controlNetwork := "unix"
	controlAddress := *controlSocket
	abstract := strings.HasPrefix(controlAddress, "@")
	if abstract {
		controlAddress = "\x00" + strings.TrimPrefix(controlAddress, "@")
	} else if strings.Contains(controlAddress, ":") {
		if !isLoopbackAddress(controlAddress) {
			return errors.New("Lantern control listener must bind to loopback only")
		}
		controlNetwork = "tcp"
	}
	if controlNetwork == "unix" && !abstract && len(controlAddress) > 100 {
		return errors.New("control socket path is too long for Android Unix sockets")
	}
	if controlNetwork == "tcp" {
		abstract = false
	}
	signalCtx, stopSignals := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stopSignals()

	// Publish the private control socket before Radiance initialization. NewLocalBackend
	// may load settings and start its first network prewarm; Android must still be
	// able to query /health and receive the real initialization error.
	if controlNetwork == "unix" && !abstract {
		if err := os.MkdirAll(filepath.Dir(*controlSocket), 0700); err != nil {
			return fmt.Errorf("create control socket directory: %w", err)
		}
		_ = os.Remove(*controlSocket)
	}
	listener, err := net.Listen(controlNetwork, controlAddress)
	if err != nil {
		return fmt.Errorf("listen on control socket: %w", err)
	}
	if controlNetwork == "unix" && !abstract {
		if err := os.Chmod(*controlSocket, 0600); err != nil {
			_ = listener.Close()
			_ = os.Remove(*controlSocket)
			return fmt.Errorf("secure control socket: %w", err)
		}
	}
	if controlNetwork == "tcp" {
		// The loopback listener is private to the app UID on Android. The
		// bearer token remains mandatory, and the actual selected port is
		// reported so Java can follow an ephemeral port without collisions.
		if addr, ok := listener.Addr().(*net.TCPAddr); ok {
			// Machine-readable marker consumed by LanternEngine before the
			// first health request. The port is otherwise unknowable when :0
			// is used and the old client repeatedly connected to port 0.
			log.Printf("LANTERN_CONTROL_PORT=%d", addr.Port)
		}
	}

	serverErr := make(chan error, 1)
	go func() {
		serverErr <- serveControl(listener, *controlToken)
	}()
	log.Printf("Lantern sidecar control socket ready; SOCKS=%s control-socket=%s", *socksAddress, listener.Addr().String())

	// TUN fd handoff (3.4.0): the app owns the VpnService and hands the
	// established TUN fd to this process over a private Unix socket with
	// SCM_RIGHTS — the split-process twin of the official app's gomobile
	// OpenTun. LanternEngine connects and sends the fd BEFORE /connect; the
	// box's OpenTun then serves a fresh dup of the master per tunnel.
	handoffPath := filepath.Join(*dataDir, "tun-handoff.sock")
	handoffErr := make(chan error, 1)
	go func() {
		handoffErr <- serveTunHandoff(handoffPath)
	}()

	if err := lanternbridge.Init(*dataDir, *logDir, *socksAddress, *locale); err != nil {
		_ = listener.Close()
		_ = os.Remove(*controlSocket)
		return fmt.Errorf("initialize Radiance: %w", err)
	}
	if signalCtx.Err() != nil {
		lanternbridge.Shutdown()
		_ = listener.Close()
		_ = os.Remove(*controlSocket)
		return nil
	}

	select {
	case <-signalCtx.Done():
		log.Printf("shutdown signal received")
	case err := <-serverErr:
		if err != nil && !errors.Is(err, net.ErrClosed) {
			lanternbridge.CancelConnect()
			_ = listener.Close()
			_ = os.Remove(*controlSocket)
			lanternbridge.Shutdown()
			return fmt.Errorf("control socket: %w", err)
		}
	}

	lanternbridge.CancelConnect()
	_ = listener.Close()
	_ = os.Remove(*controlSocket)
	lanternbridge.Shutdown()
	return nil
}
