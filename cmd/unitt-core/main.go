// Command unitt-core is the client data plane. On Android it is launched as
// nativeLibraryDir/libunitt.so and exposes a loopback UDP bridge for the TUN.
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/link"
	"github.com/unitt/unitt/internal/provider"
	"github.com/unitt/unitt/internal/tunnel"
	"github.com/unitt/unitt/internal/wire"
)

var (
	mode       = flag.String("mode", "raw", "raw")
	listen     = flag.String("listen", "127.0.0.1:9000", "loopback UDP bridge")
	linkFlag   = flag.String("link", "", "unitt:// profile link")
	carrierFl  = flag.String("carrier", "turn", "turn|direct|s3|telemost|room-*")
	providerFl = flag.String("provider", "vk", "vk|vk-anon|ok|max|jitsi|manual")
	authMode   = flag.String("auth-mode", "", "account|hashes|guest|room")
	server     = flag.String("server", "", "host:port")
	password   = flag.String("password", "", "connection password (prefer -password-stdin)")
	passStdin  = flag.Bool("password-stdin", false, "read the password from stdin")
	invite     = flag.String("invite", "", "VK/OK invite or MAX group")
	vkToken    = flag.String("vk-token", "", "VK access token")
	maxToken   = flag.String("max-token", "", "MAX account token")
	maxGroup   = flag.String("max-group", "", "MAX group id")
	jitsiRoom  = flag.String("jitsi-room", "", "Jitsi host/room")
	deviceID   = flag.String("device-id", "", "stable device id")
	obfsMode   = flag.String("obfs", "rtp-chacha", "rtp-chacha|rtp-srtp")
	transport  = flag.String("transport", "udp", "udp|tcp|tls")
	workers    = flag.Int("workers", 9, "worker count hint")
	logLevel   = flag.String("log-level", "info", "info|debug")
	showLink   = flag.Bool("print-link", false, "print the canonical link and exit")
	s3Endpoint = flag.String("s3-endpoint", "", "S3 endpoint")
	s3Region   = flag.String("s3-region", "ru-central1", "S3 region")
	s3Bucket   = flag.String("s3-bucket", "", "S3 bucket")
	s3Prefix   = flag.String("s3-prefix", "unitt", "S3 prefix")
	s3Access   = flag.String("s3-access", "", "S3 access key")
	s3Secret   = flag.String("s3-secret", "", "S3 secret key")
	roomURL    = flag.String("room-url", "", "room/WebSocket URL")
	roomID     = flag.String("room-id", "", "room id")
	roomToken  = flag.String("room-token", "", "room token")
)

func main() {
	flag.Parse()
	if *showLink {
		p := profileFromFlags()
		s, err := link.Encode(p, "")
		if err != nil {
			log.Fatal(err)
		}
		fmt.Println(s)
		return
	}
	p := profileFromFlags()
	if *passStdin || p.Server.Password == "" {
		p.Server.Password = readPassword()
	}
	if p.Server.Host == "" {
		log.Fatal("core: -server is required")
	}
	p.Defaults()

	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer cancel()

	ch, err := carrier.Dial(ctx, p, carrier.Options{Providers: provider.NewRegistry(), DeviceID: p.ID})
	if err != nil {
		log.Fatalf("carrier: %v", err)
	}
	client := tunnel.NewClient(p, deviceIDOr(p.ID))
	client.Channel = ch
	if *logLevel == "debug" {
		client.SetLogger(func(f string, a ...any) { log.Printf(f, a...) })
	}
	bridge, err := tunnel.ListenUDPBridge(*listen)
	if err != nil {
		log.Fatalf("bridge: %v", err)
	}
	defer bridge.Close()
	if err := client.Connect(ctx); err != nil {
		log.Fatalf("connect: %v", err)
	}
	fmt.Printf("CONF|%s|%s|%d\n", client.Conf.IP, strings.Join(client.Conf.DNS, ","), client.Conf.MTU)
	if err := client.Run(ctx, bridge); err != nil && ctx.Err() == nil {
		log.Fatalf("run: %v", err)
	}
}

func profileFromFlags() config.Profile {
	if *linkFlag != "" {
		p, err := link.Decode(*linkFlag)
		if err != nil {
			log.Fatalf("link: %v", err)
		}
		return p
	}
	host, port := splitHostPort(*server)
	p := config.Profile{
		ID:       deviceIDOr(""),
		Name:     "CLI",
		Carrier:  *carrierFl,
		Provider: *providerFl,
		AuthMode: *authMode,
		Invite:   first(*invite, *maxGroup),
		Mode:     *mode,
		Obfs:      *obfsMode,
		Transport: *transport,
		Workers:   *workers,
		Server: config.Server{
			Host:     host,
			Port:     port,
			Password: *password,
		},
		VKAccessToken: *vkToken,
		MAXToken:      *maxToken,
		JitsiRoom:     *jitsiRoom,
		Room: config.RoomConfig{URL: *roomURL, RoomID: *roomID, Token: *roomToken},
		S3: config.S3Config{
			Endpoint: *s3Endpoint, Region: *s3Region, Bucket: *s3Bucket,
			Prefix: *s3Prefix, AccessKey: *s3Access, SecretKey: *s3Secret,
		},
	}
	p.Defaults()
	return p
}

func splitHostPort(s string) (string, int) {
	s = strings.TrimSpace(s)
	if s == "" {
		return "", 56000
	}
	if i := strings.LastIndexByte(s, ':'); i > 0 {
		port := 0
		_, _ = fmt.Sscanf(s[i+1:], "%d", &port)
		if port > 0 {
			return s[:i], port
		}
	}
	return s, 56000
}

func readPassword() string {
	if v := os.Getenv("UNITT_PASSWORD"); v != "" {
		return v
	}
	sc := bufio.NewScanner(os.Stdin)
	if sc.Scan() {
		return strings.TrimSpace(sc.Text())
	}
	return ""
}

func deviceIDOr(id string) string {
	if id != "" {
		return id
	}
	if v := os.Getenv("UNITT_DEVICE_ID"); v != "" {
		return v
	}
	b, _ := json.Marshal(time.Now().UnixNano())
	return fmt.Sprintf("dev-%x", b[len(b)-6:])
}

func first(v ...string) string {
	for _, s := range v {
		if s != "" {
			return s
		}
	}
	return ""
}

var _ = wire.HeaderLen
