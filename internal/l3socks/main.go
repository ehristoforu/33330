package l3socks

import (
	"context"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/baseengine"
)

func Main(args []string) int {
	fs := flag.NewFlagSet("l3-socks", flag.ContinueOnError)
	tunSock := fs.String("tun-sock", "", "abstract unix socket to receive the tun fd")
	listen := fs.String("listen", "127.0.0.1:0", "socks5 listen address")
	ipv4 := fs.String("ipv4", "", "tunnel ipv4 address")
	ipv6 := fs.String("ipv6", "", "tunnel ipv6 address")
	dnsList := fs.String("dns", "1.1.1.1", "comma separated dns servers")
	mtu := fs.Int("mtu", 1280, "tunnel mtu")
	if err := fs.Parse(args); err != nil {
		return 2
	}
	if strings.TrimSpace(*tunSock) == "" {
		fmt.Fprintln(os.Stderr, "[l3socks] tun-sock required")
		return 2
	}
	cfg := Config{
		IPv4:        strings.TrimSpace(*ipv4),
		IPv6:        strings.TrimSpace(*ipv6),
		MTU:         *mtu,
		DNS:         splitList(*dnsList),
		Listen:      strings.TrimSpace(*listen),
		DialTimeout: 20 * time.Second,
		Logf: func(format string, a ...any) {
			fmt.Printf("[l3socks] "+format+"\n", a...)
		},
	}
	sigCtx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()
	fd, err := baseengine.ReceiveTUNFD(sigCtx, *tunSock, 30*time.Second)
	if err != nil {
		fmt.Printf("[l3socks] канал: %v\n", err)
		return 1
	}
	server, err := Start(fd, cfg)
	if err != nil {
		_ = fd.Close()
		fmt.Printf("[l3socks] запуск: %v\n", err)
		return 1
	}
	fmt.Printf("READY|port=%d\n", server.Port())
	code := 0
	select {
	case <-sigCtx.Done():
	case <-server.Done():
		if sigCtx.Err() == nil {
			code = 1
		}
	}
	server.Close()
	return code
}

func splitList(raw string) []string {
	parts := strings.FieldsFunc(raw, func(r rune) bool {
		return r == ',' || r == ';' || r == ' ' || r == '\n' || r == '\r' || r == '\t'
	})
	out := make([]string, 0, len(parts))
	for _, part := range parts {
		clean := strings.TrimSpace(part)
		if clean != "" {
			out = append(out, clean)
		}
	}
	return out
}
