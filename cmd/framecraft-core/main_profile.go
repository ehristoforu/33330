package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"strings"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/link"
	"github.com/framecraft/framecraft/internal/provider"
	"github.com/framecraft/framecraft/internal/tunnel"
	"github.com/framecraft/framecraft/internal/wire"
)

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
	if v := os.Getenv("FRAMECRAFT_PASSWORD"); v != "" {
		feedStdinLines()
		return v
	}
	sc := bufio.NewScanner(os.Stdin)
	var first string
	if sc.Scan() {
		first = strings.TrimSpace(sc.Text())
	}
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
	if v := os.Getenv("FRAMECRAFT_DEVICE_ID"); v != "" {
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
