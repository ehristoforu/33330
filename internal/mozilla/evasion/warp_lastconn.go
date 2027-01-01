package evasion

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// lastConnection is the engine's lastConn file.
type lastConnection struct {
	peer, profile, carrier string
	recent                 []string
}

// parseLastConn reads the engine's lastConn file at path (a few TOML
// keys: peer, profile, carrier, and the list recent); empty when it is not
// there.
func parseLastConn(path string) lastConnection {
	var c lastConnection
	raw, err := os.ReadFile(path)
	if err != nil {
		return c
	}
	inRecent := false
	for _, line := range strings.Split(string(raw), "\n") {
		line = strings.TrimSpace(line)
		if inRecent {
			if strings.HasPrefix(line, "]") {
				inRecent = false
				continue
			}
			if v := unquote(strings.TrimSuffix(line, ",")); v != "" {
				c.recent = append(c.recent, v)
			}
			continue
		}
		key, value, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		value = strings.TrimSpace(value)
		switch strings.TrimSpace(key) {
		case "peer":
			c.peer = unquote(value)
		case "profile":
			c.profile = unquote(value)
		case "carrier":
			c.carrier = unquote(value)
		case "recent":
			inner, ok := strings.CutPrefix(value, "[")
			if !ok {
				continue
			}
			inner, closed := strings.CutSuffix(inner, "]")
			for _, v := range strings.Split(inner, ",") {
				if v = unquote(strings.TrimSpace(v)); v != "" {
					c.recent = append(c.recent, v)
				}
			}
			inRecent = !closed
		}
	}
	return c
}

func unquote(s string) string {
	s = strings.TrimSpace(s)
	if len(s) >= 2 && s[0] == '"' && s[len(s)-1] == '"' {
		return s[1 : len(s)-1]
	}
	return ""
}

// writeLastConn hands the engine addrs, the first as its last gateway and
// the rest as the ones it tries after it, with h's carrier and profile.
func writeLastConn(dir string, h gatewayHistory, addrs []string) {
	if len(addrs) == 0 {
		return
	}
	var b strings.Builder
	fmt.Fprintf(&b, "peer = %q\n", addrs[0])
	if h.Profile != "" {
		fmt.Fprintf(&b, "profile = %q\n", h.Profile)
	}
	if h.Carrier != "" {
		fmt.Fprintf(&b, "carrier = %q\n", h.Carrier)
	}
	b.WriteString("recent = [\n")
	for _, a := range addrs {
		fmt.Fprintf(&b, "    %q,\n", a)
	}
	b.WriteString("]\n")
	_ = writePrivate(filepath.Join(dir, lastConn), []byte(b.String()))
}
