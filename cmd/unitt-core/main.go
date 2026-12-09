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
	"net"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"github.com/unitt/unitt/internal/carrier"
	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/dnsfix"
	"github.com/unitt/unitt/internal/link"
	"github.com/unitt/unitt/internal/provider"
	"github.com/unitt/unitt/internal/tunnel"
	"github.com/unitt/unitt/internal/turn"
	"github.com/unitt/unitt/internal/wgmode"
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
	rawPort    = flag.Int("raw-port", 0, "peer port for raw/direct mode (0 = 56003)")
	password   = flag.String("password", "", "connection password (prefer -password-stdin)")
	passStdin  = flag.Bool("password-stdin", false, "read the password from stdin")
	invite     = flag.String("invite", "", "VK/OK invite or MAX group")
	vkToken    = flag.String("vk-token", "", "VK access token")
	maxToken   = flag.String("max-token", "", "MAX account token")
	maxGroup   = flag.String("max-group", "", "MAX group id")
	warpConfig = flag.String("warp-config", "", "WireGuard ini for mode=warp (Endpoint = TURN peer)")
	jitsiRoom  = flag.String("jitsi-room", "", "Jitsi host/room")
	deviceID   = flag.String("device-id", "", "stable device id")
	obfsMode   = flag.String("obfs", "rtp-chacha", "rtp-chacha|rtp-srtp")
	wrapSalt   = flag.String("wrap-salt", "", "obfs hkdf salt family: wdtt|mrtt|csqtt|unitt (default wdtt)")
	transport  = flag.String("transport", "udp", "udp|tcp|tls")
	workers    = flag.Int("workers", 9, "worker count hint")
	mtuFlag    = flag.Int("mtu", 0, "MTU override (0 = profile/default)")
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
	turnURLs   = flag.String("turn-urls", "", "comma-separated manual TURN URLs")
	turnUser   = flag.String("turn-user", "", "manual TURN username")
	turnPass   = flag.String("turn-pass", "", "manual TURN password")
	tunSock    = flag.String("tun-sock", "", "unix socket path to receive TUN fd from (wg mode, android)")
	diagMode   = flag.Bool("diag", false, "run step-by-step diagnostics and exit")
	dnsServers = flag.String("dns-servers", "", "comma-separated DNS servers from the app/network")
	keepAlive  = flag.Int("keepalive", 0, "keepalive interval seconds (0 = qWDTT 8-16s)")
	probeFlag  = flag.Bool("probe", true, "probe the tunnel after connect (ping, geo, speed)")
	probeAuto  = flag.Bool("probe-auto", true, "run the first probe automatically after connect")
	genKey     = flag.Bool("genkey", false, "generate a WireGuard keypair and exit")
	warpReg    = flag.Bool("warp-register", false, "register a Cloudflare WARP device and print the ini")
)

// probeReq приходит из stdin-команды PROBE, когда пользователь просит
// повторить проверку из UI.
var probeReq = make(chan struct{}, 1)

func main() {
	flag.Parse()
	log.SetFlags(0)
	turn.Debug.Store(*logLevel == "debug")
	if *genKey {
		priv, pub, err := wgmode.GenerateKeyPair()
		if err != nil {
			fmt.Printf("ERR|genkey: %v\n", err)
			os.Exit(1)
		}
		fmt.Printf("WGKEY|%s|%s\n", priv, pub)
		return
	}
	if *warpReg {
		ini, err := wgmode.RegisterWarp(context.Background())
		if err != nil {
			fmt.Printf("ERR|warp-register: %v\n", err)
			os.Exit(1)
		}
		fmt.Printf("WGWARP|%s\n", wgmode.EncodeWGConf(ini))
		return
	}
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
		p.VKAccessToken = os.Getenv("UNITT_VK_TOKEN")
	}
	if p.MAXToken == "" {
		p.MAXToken = os.Getenv("UNITT_MAX_TOKEN")
	}
	p.Defaults()
	if *warpConfig != "" {
		p.Warp = *warpConfig
	}
	if p.Mode == config.ModeWarp {
		host, port, err := warpPeer(p.Warp)
		if err != nil {
			fmt.Printf("ERR|warp: %v\n", err)
			os.Exit(1)
		}
		p.Server.Host, p.Server.Port = host, port
	}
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
	// Закрытие канала отпускает TURN-аллокации при выходе, иначе VK держит
	// квоту и следующий запуск получает 486 Allocation Quota Reached.
	defer ch.Close()
	if p.Mode == "wg" {
		runWGMode(ctx, p, ch)
		return
	}
	if p.Mode == config.ModeWarp {
		runWarpMode(ctx, p, ch)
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

// runWGMode — классический путь qWDTT: TURN → DTLS → GETCONF → WireGuard.
// Печатает WGCONF|<base64 ini>, затем либо поднимает in-core WG-устройство на
// TUN-fd из -tun-sock (android), либо проксирует локальный UDP (desktop).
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

// runWarpMode гоняет WireGuard по публичному конфигу через TURN-канал.
// Сервер WARP не понимает GETCONF, поэтому конфиг берётся локально, а
// Endpoint из него становится пиром TURN.
func runWarpMode(ctx context.Context, p config.Profile, ch carrier.Channel) {
	fmt.Println("STAGE|auth|warp local config")
	fmt.Printf("WGCONF|%s\n", wgmode.EncodeWGConf(p.Warp))
	relay, err := wgmode.NewRelay(ctx, "127.0.0.1:"+wgmode.LocalPort, 1)
	if err != nil {
		fmt.Printf("ERR|relay: %v\n", err)
		os.Exit(1)
	}
	defer relay.Close()
	relay.AddRaw(wgmode.ConnForChannel(ch))
	if *tunSock != "" {
		f, err := wgmode.ReceiveFD(ctx, *tunSock, 60*time.Second)
		if err != nil {
			fmt.Printf("ERR|tunfd: %v\n", err)
			os.Exit(1)
		}
		if err := wgmode.RunDevice(ctx, relay, f, p.Warp, log.Printf); err != nil && ctx.Err() == nil {
			fmt.Printf("ERR|run: %v\n", err)
			os.Exit(1)
		}
		return
	}
	<-ctx.Done()
}

// warpPeer достаёт host:port из [Peer] Endpoint.
func warpPeer(ini string) (string, int, error) {
	cfg, err := wgmode.ParseWGConfig(ini)
	if err != nil {
		return "", 0, err
	}
	host, portText, err := net.SplitHostPort(cfg.Endpoint)
	if err != nil {
		return "", 0, fmt.Errorf("Endpoint: %w", err)
	}
	port, err := strconv.Atoi(portText)
	if err != nil || port <= 0 {
		return "", 0, fmt.Errorf("Endpoint port: %q", portText)
	}
	return host, port, nil
}

// addWGWorkers дозаводит DTLS-потоки и подключает их к relay. Каждый шлёт
// AUTH тому же устройству; qWDTT-сервер затем проксирует их WG-пакеты.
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
		ID:        deviceIDOr(*deviceID),
		Name:      "CLI",
		Carrier:   *carrierFl,
		Provider:  *providerFl,
		AuthMode:  *authMode,
		Invite:    first(*invite, *maxGroup),
		Mode:      *mode,
		Obfs:      *obfsMode,
		WrapSalt:  *wrapSalt,
		Transport: *transport,
		Workers:   *workers,
		MTU:       *mtuFlag,
		Server: config.Server{
			Host:     host,
			Port:     port,
			RawPort:  *rawPort,
			Password: *password,
		},
		VKAccessToken: *vkToken,
		MAXToken:      *maxToken,
		JitsiRoom:     *jitsiRoom,
		TurnURLs:      splitCSV(*turnURLs),
		TurnUser:      *turnUser,
		TurnPass:      *turnPass,
		Room:          config.RoomConfig{URL: *roomURL, RoomID: *roomID, Token: *roomToken},
		S3: config.S3Config{
			Endpoint: *s3Endpoint, Region: *s3Region, Bucket: *s3Bucket,
			Prefix: *s3Prefix, AccessKey: *s3Access, SecretKey: *s3Secret,
		},
		Warp: *warpConfig,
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
		feedStdinLines()
		return v
	}
	sc := bufio.NewScanner(os.Stdin)
	var first string
	if sc.Scan() {
		first = strings.TrimSpace(sc.Text())
	}
	// stdin остаётся открытым: приложение докидывает TURN_CREDS|...,
	// как в qWDTT (TURN_CREDS|... в stdin Go-ядра).
	go func() {
		for sc.Scan() {
			handleStdinLine(sc.Text())
		}
	}()
	return first
}

func feedStdinLines() {
	go func() {
		sc := bufio.NewScanner(os.Stdin)
		for sc.Scan() {
			handleStdinLine(sc.Text())
		}
	}()
}

// handleStdinLine делит stdin между TURN_CREDS (qWDTT) и PROBE (повтор
// проверки из UI).
func handleStdinLine(line string) {
	if strings.EqualFold(strings.TrimSpace(line), "PROBE") {
		select {
		case probeReq <- struct{}{}:
		default:
		}
		return
	}
	provider.HandleStdinLine(line)
}

func probeLoop(ctx context.Context, c *tunnel.Client) {
	time.Sleep(500 * time.Millisecond)
	for {
		select {
		case <-ctx.Done():
			return
		case <-probeReq:
			emitProbe(ctx, c)
		}
	}
}

func emitProbe(ctx context.Context, c *tunnel.Client) {
	res := c.Probe(ctx, 2<<20, 512<<10)
	if !res.Supported {
		fmt.Printf("PROBE|error|%s\n", nonEmpty(res.Err, "unsupported"))
		return
	}
	fmt.Printf("PROBE|result|inet=%s|ping=%d|ip=%s|country=%s\n",
		boolText(res.Inet, "ok", "fail"), res.PingMS, res.IP, res.Country)
	fmt.Printf("PROBE|speed|down=%.1f|up=%.1f\n", res.DownMbps, res.UpMbps)
}

func nonEmpty(v, fallback string) string {
	if strings.TrimSpace(v) == "" {
		return fallback
	}
	return v
}

func boolText(v bool, yes, no string) string {
	if v {
		return yes
	}
	return no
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

func splitCSV(s string) []string {
	var out []string
	for _, p := range strings.Split(s, ",") {
		p = strings.TrimSpace(p)
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

var _ = wire.HeaderLen
