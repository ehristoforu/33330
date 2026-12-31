package main

import (
	"bufio"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"regexp"
	"strings"
	"sync"
	"syscall"
	"time"

	"RawlineCore/mobile"
)

type stdoutSink struct {
	mu sync.Mutex
	w  *bufio.Writer
}

var (
	linkPattern = regexp.MustCompile(`(?i)\b(vless|vmess|trojan|ss|ssr|hysteria2?|hy2|tuic|anytls|shadowtls|wireguard|wg|socks5?|https?)://[^\s"']+`)
	uuidPattern = regexp.MustCompile(`(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b`)
	keyPattern  = regexp.MustCompile(`(?i)\b(password|passwd|uuid|pbk|public[_-]?key|private[_-]?key|short[_-]?id|sid|token|secret|encryption|obfs-password|auth_str)[=:]\s*[^\s,;&"'}\]]+`)
)

func redactLine(line string) string {
	line = linkPattern.ReplaceAllString(line, "$1=***")
	line = uuidPattern.ReplaceAllString(line, "***")
	line = keyPattern.ReplaceAllString(line, "$1=***")
	return strings.TrimRight(line, "\r\n")
}

func (s *stdoutSink) Write(level int32, message string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, line := range strings.Split(message, "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		fmt.Fprintf(s.w, "XRAY|%d|%s\n", level, redactLine(line))
	}
	_ = s.w.Flush()
}

func readFile(path string) (string, error) {
	if path == "" {
		return "", nil
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	return string(data), nil
}

func printBalancer(instance *mobile.Instance) {
	statuses := instance.QueryAutoSelectors()
	if statuses == nil {
		return
	}
	alive, total := int32(0), int32(0)
	for statuses.HasNext() {
		status := statuses.Next()
		if status == nil {
			continue
		}
		total += status.MembersTotal
		alive += status.MembersAlive
		members := status.Members()
		if members == nil {
			continue
		}
		for members.HasNext() {
			member := members.Next()
			if member == nil || member.Tag == "" {
				continue
			}
			sel := 0
			if member.Selected {
				sel = 1
			}
			fmt.Printf("XRAY_MEMBER|tag=%s|state=%s|avg=%d|min=%d|max=%d|samples=%d|sel=%d|error=%s\n",
				member.Tag, member.State, member.AverageMs, member.MinMs, member.MaxMs, member.Samples, sel,
				strings.ReplaceAll(strings.ReplaceAll(member.LastError, "|", " "), "\n", " "))
		}
	}
	fmt.Printf("XRAY_BALANCER|alive=%d|total=%d\n", alive, total)
}

func main() {
	singBoxPath := flag.String("singbox-file", "", "sing-box config JSON path")
	xrayPath := flag.String("xray-file", "", "Xray config JSON path")
	dataDir := flag.String("data-dir", "", "writable working directory")
	dnsFlag := flag.String("dns-server", "1.1.1.1,8.8.8.8", "comma-separated local DNS servers")
	platformFile := flag.String("platform-file", "", "network snapshot JSON path from the Android platform")
	flag.Parse()

	if *singBoxPath == "" || *dataDir == "" {
		fmt.Fprintln(os.Stderr, "missing --singbox-file or --data-dir")
		os.Exit(2)
	}
	if err := os.MkdirAll(*dataDir, 0o700); err != nil {
		fmt.Fprintln(os.Stderr, "data dir:", err)
		os.Exit(1)
	}

	coreConfig, err := readFile(*singBoxPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "read config:", err)
		os.Exit(1)
	}
	xrayConfig, err := readFile(*xrayPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "read xray config:", err)
		os.Exit(1)
	}

	working := *dataDir + "/working"
	temp := *dataDir + "/temp"
	if err := mobile.Setup(&mobile.SetupOptions{
		BasePath:    *dataDir,
		WorkingPath: working,
		TempPath:    temp,
		LogMaxLines: 1024,
		Debug:       false,
	}); err != nil {
		fmt.Fprintln(os.Stderr, "setup:", err)
		os.Exit(1)
	}

	sink := &stdoutSink{w: bufio.NewWriter(os.Stdout)}
	mobile.SetLogSink(sink)

	var dnsServers []string
	for _, server := range strings.Split(*dnsFlag, ",") {
		server = strings.TrimSpace(server)
		if server != "" {
			dnsServers = append(dnsServers, server)
		}
	}
	platform := newGoPlatform(dnsServers, *platformFile)
	if prunedCore, pruneErr := pruneSingBox(coreConfig); pruneErr == nil {
		coreConfig = prunedCore
	}
	if xrayConfig != "" {
		if prunedXray, prunedSing, xrayErr := pruneXray(xrayConfig, coreConfig); xrayErr == nil {
			xrayConfig = prunedXray
			coreConfig = prunedSing
		}
	}
	options := &mobile.StartOptions{
		CoreConfig:              coreConfig,
		NeedXray:                xrayConfig != "",
		XrayConfig:              xrayConfig,
		XrayOutboundDNSStrategy: "UseIP",
	}
	instance, err := mobile.NewInstance(platform, options)
	if err != nil {
		fmt.Fprintln(os.Stderr, "instance:", err)
		os.Exit(1)
	}
	if err := instance.Start(); err != nil {
		fmt.Fprintln(os.Stderr, "start:", err)
		os.Exit(1)
	}
	fmt.Printf("XRAY_CORE|sing-box=%s|xray=%s\n", mobile.Version(), mobile.XrayVersion())

	stopPrint := make(chan struct{})
	go func() {
		ticker := time.NewTicker(5 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ticker.C:
				printBalancer(instance)
			case <-stopPrint:
				return
			}
		}
	}()

	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGTERM, syscall.SIGINT)
	<-signals
	close(stopPrint)
	_ = instance.Close()
	mobile.SetLogSink(nil)
}
