package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/link"
	"github.com/framecraft/framecraft/internal/server"
	"github.com/framecraft/framecraft/internal/tunnel"
)

var (
	configPath  = flag.String("config", "/etc/framecraft/framecraft.json", "path to server config")
	genConfig   = flag.String("gen-config", "", "write a new config to this path and exit")
	genLink     = flag.Bool("gen-link", false, "print a framecraft:// link for the first access entry and exit")
	genProto    = flag.String("gen-link-protocol", "", "protocol for -gen-link (qwdtt, csqtt, mrtt, olcrtc, openflux, ...)")
	genMethod   = flag.String("gen-link-method", "", "method for -gen-link (raw, dtls, wg, socks, ws, turn, s3, webrtc, probe)")
	genCarrier  = flag.String("gen-link-carrier", "", "carrier for -gen-link (direct, turn, s3, ...)")
	genProvider = flag.String("gen-link-provider", "", "provider for -gen-link (manual, vk, ok, max, jitsi, ...)")
	genMode     = flag.String("gen-link-mode", "", "mode for -gen-link (raw, socks, dtls)")
	genName     = flag.String("gen-link-name", "", "profile name for -gen-link")
	genInvite   = flag.String("gen-link-invite", "", "invite/call link for -gen-link")
	noNAT       = flag.Bool("no-nat", false, "do not configure iptables/NAT")
	version     = flag.Bool("version", false, "print version")
	adminAddr   = flag.String("admin-listen", "", "override admin listen address")
	listenAddr  = flag.String("listen", "", "override carrier listen address")
	rawAddr     = flag.String("raw-listen", "", "override raw listen address")
	dtlsAddr    = flag.String("dtls-listen", "", "override DTLS listen address")
	dnsList     = flag.String("dns", "", "comma-separated DNS servers")
	subnetCIDR  = flag.String("subnet", "", "client subnet CIDR")
	tunName     = flag.String("tun", "", "TUN interface name")
	publicHost  = flag.String("public-host", "", "public host for links")
	accessFile  = flag.String("access-file", "", "file with owner password (avoid argv)")
)

func main() {
	flag.Parse()
	if *version {
		fmt.Println("framecraft-server", server.Version)
		return
	}
	if *genConfig != "" {
		if err := writeDefaultConfig(*genConfig); err != nil {
			log.Fatal(err)
		}
		fmt.Println("wrote", *genConfig)
		return
	}
	cfg, err := config.LoadServer(*configPath)
	if err != nil {
		log.Fatalf("config: %v", err)
	}
	if *adminAddr != "" {
		cfg.AdminListen = *adminAddr
	}
	if *listenAddr != "" {
		cfg.Listen = *listenAddr
	}
	if *rawAddr != "" {
		cfg.RawListen = *rawAddr
	}
	if *dtlsAddr != "" {
		cfg.DTLSListen = *dtlsAddr
	}
	if *dnsList != "" {
		cfg.DNS = []string{}
		for _, d := range strings.Split(*dnsList, ",") {
			if d = strings.TrimSpace(d); d != "" {
				cfg.DNS = append(cfg.DNS, d)
			}
		}
	}
	if *subnetCIDR != "" {
		cfg.Subnet = *subnetCIDR
	}
	if *tunName != "" {
		cfg.TunName = *tunName
	}
	if *publicHost != "" {
		cfg.PublicHost = *publicHost
	}
	if *accessFile != "" {
		b, err := os.ReadFile(*accessFile)
		if err != nil {
			log.Fatalf("access-file: %v", err)
		}
		pw := strings.TrimSpace(string(b))
		if pw == "" {
			log.Fatal("access-file: empty password")
		}
		if len(cfg.Access) == 0 {
			cfg.Access = []config.Access{{ID: "owner", Label: "Owner", Password: pw}}
		} else {
			cfg.Access[0].Password = pw
		}
	}
	dir := filepath.Dir(*configPath)
	store, err := server.NewStore(cfg, dir)
	if err != nil {
		log.Fatalf("store: %v", err)
	}
	if *genLink {
		proto := *genProto
		if proto == "" {
			proto = config.ProtocolQWDTT
		}
		protocol, ok := link.NormalizeProtocol(proto)
		if !ok {
			log.Fatalf("gen-link: unknown protocol %q", proto)
		}
		methodRaw := *genMethod
		if methodRaw == "" {
			methodRaw = link.DefaultMethod(protocol)
		}
		method, ok := link.NormalizeMethod(methodRaw)
		if !ok {
			log.Fatalf("gen-link: unknown method %q", methodRaw)
		}
		mode := *genMode
		if mode == "" {
			if method == config.MethodDTLS {
				mode = config.ModeDTLS
			} else if method == config.MethodSocks {
				mode = config.ModeSocks
			} else {
				mode = config.ModeRaw
			}
		}
		carrier := *genCarrier
		if carrier == "" {
			carrier = config.CarrierDirect
		}
		provider := *genProvider
		if provider == "" {
			provider = config.ProviderManual
		}
		name := *genName
		if name == "" {
			name = cfg.Name
		}
		p := config.Profile{
			Name:     name,
			Protocol: protocol,
			Method:   method,
			Carrier:  carrier,
			Provider: provider,
			Invite:   *genInvite,
			Mode:     mode,
			Server: config.Server{
				Host:     cfg.PublicHost,
				Port:     config.ParsePort(cfg.Listen, 56000),
				RawPort:  config.ParsePort(cfg.RawListen, 56003),
				Password: cfg.Access[0].Password,
			},
		}
		p.Defaults()
		s, err := link.Encode(p, "")
		if err != nil {
			log.Fatalf("gen-link: %v", err)
		}
		fmt.Println(s)
		return
	}

	tun, err := tunnel.OpenTun(cfg.TunName)
	if err != nil {
		log.Fatalf("tun: %v", err)
	}
	defer tun.Close()
	if !*noNAT {
		if err := server.SetupNAT(cfg.TunName, cfg.Subnet); err != nil {
			log.Fatalf("nat: %v", err)
		}
	}
	_, subnet, _ := net.ParseCIDR(cfg.Subnet)
	h := tunnel.NewServer(tun, store, cfg.DNS, cfg.MTU, subnet)
	h.Debug = cfg.LogLevel == "debug"
	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer cancel()
	h.Start(ctx)
	go func() {
		<-ctx.Done()
		tun.Close()
	}()

	started := 0
	if cfg.Listen != "" {
		l, err := server.ListenUDP(cfg.Listen, h, store, cfg.ObfsCompat)
		if err != nil {
			log.Fatalf("listen %s: %v", cfg.Listen, err)
		}
		go func() {
			if err := l.Run(ctx); err != nil && ctx.Err() == nil {
				log.Printf("listen %s: %v", cfg.Listen, err)
			}
		}()
		if tl, err := server.ListenTCP(cfg.Listen, h); err == nil {
			go func() {
				if err := tl.Run(ctx); err != nil && ctx.Err() == nil {
					log.Printf("tcp listen %s: %v", cfg.Listen, err)
				}
			}()
		} else {
			log.Printf("tcp listen %s skipped: %v", cfg.Listen, err)
		}
		started++
	}
	if cfg.RawListen != "" && cfg.RawListen != cfg.Listen {
		l, err := server.ListenUDP(cfg.RawListen, h, store, cfg.ObfsCompat)
		if err != nil {
			log.Fatalf("raw listen %s: %v", cfg.RawListen, err)
		}
		go func() {
			if err := l.Run(ctx); err != nil && ctx.Err() == nil {
				log.Printf("raw listen %s: %v", cfg.RawListen, err)
			}
		}()
		started++
	}
	if cfg.DTLSListen != "" {
		wgSubnet := "10.78.0.0/16"
		wgTun := cfg.TunName + "wg"
		if len(wgTun) > 15 {
			wgTun = "framecraftwg0"
		}
		wgs, err := server.NewWGServer(wgTun, wgSubnet, cfg.MTU)
		if err != nil {
			log.Fatalf("wg: %v", err)
		}
		defer wgs.Close()
		if !*noNAT {
			if err := server.SetupNAT(wgTun, wgSubnet); err != nil {
				log.Printf("wg nat: %v", err)
			}
		}
		dl, err := server.ListenDTLS(cfg.DTLSListen, store, wgs, cfg.DNS, cfg.MTU)
		if err != nil {
			log.Fatalf("dtls listen %s: %v", cfg.DTLSListen, err)
		}
		go func() {
			if err := dl.Run(ctx); err != nil && ctx.Err() == nil {
				log.Printf("dtls listen %s: %v", cfg.DTLSListen, err)
			}
		}()
		started++
	}
	if cfg.S3.Bucket != "" {
		go func() {
			l := server.NewS3Listener(cfg.S3, h, store.Passwords)
			if err := l.Run(ctx); err != nil && ctx.Err() == nil {
				log.Printf("s3 listener: %v", err)
			}
		}()
		started++
	}
	if started == 0 {
		log.Fatal("no listeners configured")
	}

	token, _ := server.LoadToken(cfg.AdminTokenFile)
	if cfg.AdminListen != "" && len(token) > 0 {
		adm := &server.Admin{Store: store, Token: token, Cfg: cfg, Start: time.Now(), OnRestart: cancel}
		srv := &http.Server{Addr: cfg.AdminListen, Handler: adm.Handler(), ReadHeaderTimeout: 5 * time.Second}
		go func() {
			var err error
			if cfg.AdminCert != "" && cfg.AdminKey != "" {
				srv.TLSConfig = &tls.Config{MinVersion: tls.VersionTLS12}
				err = srv.ListenAndServeTLS(cfg.AdminCert, cfg.AdminKey)
			} else {
				err = srv.ListenAndServe()
			}
			if err != nil && err != http.ErrServerClosed {
				log.Printf("admin: %v", err)
			}
		}()
		go func() {
			<-ctx.Done()
			sh, c := context.WithTimeout(context.Background(), 3*time.Second)
			defer c()
			_ = srv.Shutdown(sh)
		}()
	}
	server.Logf("info", "framecraft-server %s listening %s / %s tun=%s subnet=%s protocols=%v methods=%v", server.Version, cfg.Listen, cfg.RawListen, cfg.TunName, cfg.Subnet, server.SupportedProtocols(), server.SupportedMethods())
	<-ctx.Done()
	_ = store.Close()
}

func writeDefaultConfig(path string) error {
	pw := randomPassword(16)
	diag := randomHex(32)
	token := randomHex(32)
	dir := filepath.Dir(path)
	_ = os.MkdirAll(dir, 0o700)
	tokenPath := filepath.Join(dir, "admin.token")
	if err := os.WriteFile(tokenPath, []byte(token+"\n"), 0o600); err != nil {
		return err
	}
	cfg := config.ServerConfig{
		Version:        1,
		Name:           "FrameCraft VPS",
		Listen:         "0.0.0.0:56000",
		RawListen:      "0.0.0.0:56003",
		AdminListen:    "127.0.0.1:56002",
		AdminTokenFile: tokenPath,
		DNS:            []string{"1.1.1.1", "1.0.0.1"},
		Subnet:         "10.77.0.0/16",
		TunName:        "framecraft0",
		MTU:            1280,
		PublicHost:     "",
		DiagKey:        diag,
		ObfsCompat:     true,
		Access: []config.Access{{
			ID: "owner", Label: "Owner", Password: pw, MaxDevices: 0,
		}},
	}
	return config.Save(path, cfg)
}

func randomPassword(n int) string {
	const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
	b := make([]byte, n)
	raw := randomBytes(n)
	for i := range b {
		b[i] = alphabet[int(raw[i])%len(alphabet)]
	}
	return string(b)
}

func randomHex(n int) string { return hex.EncodeToString(randomBytes(n)) }

func randomBytes(n int) []byte {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return b
}

var _ = base64.StdEncoding
