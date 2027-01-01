package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/framecraft/framecraft/internal/carrier"
	"github.com/framecraft/framecraft/internal/dnsfix"
	"github.com/framecraft/framecraft/internal/link"
	"github.com/framecraft/framecraft/internal/provider"
	"github.com/framecraft/framecraft/internal/tunnel"
	"github.com/framecraft/framecraft/internal/turn"
)

var (
	mode       = flag.String("mode", "raw", "raw")
	listen     = flag.String("listen", "127.0.0.1:9000", "loopback UDP bridge")
	linkFlag   = flag.String("link", "", "profile link (qwdtt://, csqtt://, mrtt://, freeturn://, olcrtc://, openflux://)")
	carrierFl  = flag.String("carrier", "turn", "turn|direct|s3|telemost|room-*")
	providerFl = flag.String("provider", "vk", "vk|vk-anon|ok|max|jitsi|manual")
	authMode   = flag.String("auth-mode", "", "account|hashes|guest|room")
	server     = flag.String("server", "", "host:port")
	rawPort    = flag.Int("raw-port", 0, "peer port for raw/direct mode (0 = 56003)")
	password   = flag.String("password", "", "connection password (prefer -password-stdin)")
	passStdin  = flag.Bool("password-stdin", false, "read the password from stdin")
	invite     = flag.String("invite", "", "VK/OK invite or MAX group")
	vkToken    = flag.String("vk-token", "", "VK access token")
	maxToken   = flag.String("max-token", "", "MAX account token")
	maxGroup   = flag.String("max-group", "", "MAX group id")
	jitsiRoom  = flag.String("jitsi-room", "", "Jitsi host/room")
	deviceID   = flag.String("device-id", "", "stable device id")
	obfsMode   = flag.String("obfs", "rtp-chacha", "rtp-chacha|rtp-srtp")
	wrapSalt   = flag.String("wrap-salt", "", "obfs hkdf salt family: wdtt|mrtt|csqtt|framecraft (default wdtt)")
	transport  = flag.String("transport", "udp", "udp|tcp|tls")
	workers    = flag.Int("workers", 9, "worker count hint")
	mtuFlag    = flag.Int("mtu", 0, "MTU override (0 = profile/default)")
	logLevel   = flag.String("log-level", "info", "info|debug")
	showLink   = flag.Bool("print-link", false, "print the canonical link and exit")
	s3Endpoint = flag.String("s3-endpoint", "", "S3 endpoint")
	s3Region   = flag.String("s3-region", "ru-central1", "S3 region")
	s3Bucket   = flag.String("s3-bucket", "", "S3 bucket")
	s3Prefix   = flag.String("s3-prefix", "framecraft", "S3 prefix")
	s3Access   = flag.String("s3-access", "", "S3 access key")
	s3Secret   = flag.String("s3-secret", "", "S3 secret key")
	roomURL    = flag.String("room-url", "", "room/WebSocket URL")
	roomID     = flag.String("room-id", "", "room id")
	roomToken  = flag.String("room-token", "", "room token")
	turnURLs   = flag.String("turn-urls", "", "comma-separated manual TURN URLs")
	turnUser   = flag.String("turn-user", "", "manual TURN username")
	turnPass   = flag.String("turn-pass", "", "manual TURN password")
	tunSock    = flag.String("tun-sock", "", "unix socket path to receive TUN fd from (wg mode, android)")
	diagMode   = flag.Bool("diag", false, "run step-by-step diagnostics and exit")
	dnsServers = flag.String("dns-servers", "", "comma-separated DNS servers from the app/network")
	keepAlive  = flag.Int("keepalive", 0, "keepalive interval seconds (0 = qWDTT 8-16s)")
	probeFlag  = flag.Bool("probe", true, "probe the tunnel after connect (ping, geo, speed)")
	probeAuto  = flag.Bool("probe-auto", true, "run the first probe automatically after connect")
)

var probeReq = make(chan struct{}, 1)

func main() {
	flag.Parse()
	log.SetFlags(0)
	turn.Debug.Store(*logLevel == "debug")
	if *showLink {
		p := profileFromFlags()
		s, err := link.Encode(p, "")
		if err != nil {
			log.Fatal(err)
		}
		fmt.Println(s)
		return
	}
	dnsfix.Install(strings.Split(*dnsServers, ","))
	p := profileFromFlags()
	if *passStdin || p.Server.Password == "" {
		p.Server.Password = readPassword()
	}
	if p.VKAccessToken == "" {
		p.VKAccessToken = os.Getenv("FRAMECRAFT_VK_TOKEN")
	}
	if p.MAXToken == "" {
		p.MAXToken = os.Getenv("FRAMECRAFT_MAX_TOKEN")
	}
	p.Defaults()
	fmt.Printf("STAGE|workers|%d\n", p.Workers)

	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer cancel()

	if p.Server.Host == "" {
		fmt.Println("ERR|server host is required")
		os.Exit(1)
	}

	if *diagMode {
		runDiagnostics(ctx, p)
		return
	}

	fmt.Printf("STAGE|carrier|%s/%s\n", p.Carrier, p.Provider)
	ch, err := carrier.Dial(ctx, p, carrier.Options{Providers: provider.NewRegistry(), DeviceID: p.ID})
	if err != nil {
		fmt.Printf("ERR|carrier: %v\n", err)
		os.Exit(1)
	}
	defer ch.Close()
	if p.Mode == "wg" {
		runWGMode(ctx, p, ch)
		return
	}
	fmt.Println("STAGE|auth|sending AUTH")
	client := tunnel.NewClient(p, deviceIDOr(p.ID))
	client.Channel = ch
	if *keepAlive > 0 {
		client.SetKeepAlive(time.Duration(*keepAlive) * time.Second)
	}
	if *logLevel == "debug" {
		client.SetLogger(func(f string, a ...any) { log.Printf(f, a...) })
	}
	bridge, err := tunnel.ListenUDPBridge(*listen)
	if err != nil {
		_ = ch.Close()
		fmt.Printf("ERR|bridge: %v\n", err)
		os.Exit(1)
	}
	defer bridge.Close()
	if err := client.Connect(ctx); err != nil {
		_ = ch.Close()
		fmt.Printf("ERR|connect: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("CONF|%s|%s|%d\n", client.Conf.IP, strings.Join(client.Conf.DNS, ","), client.Conf.MTU)
	if *probeFlag {
		go probeLoop(ctx, client)
		if *probeAuto {
			select {
			case probeReq <- struct{}{}:
			default:
			}
		}
	}
	if err := client.Run(ctx, bridge); err != nil && ctx.Err() == nil {
		fmt.Printf("ERR|run: %v\n", err)
		os.Exit(1)
	}
}
