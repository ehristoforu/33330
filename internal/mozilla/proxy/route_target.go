package proxy

import (
	"net"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// throughMozilla is authority as it can go through Guardian, which connects
// to web ports only: git over SSH to GitHub (github.com:22) goes to
// ssh.github.com:443, GitHub's SSH server on the HTTPS port, with the same
// protocol and host keys; Google's push server on its own ports goes to
// the same server's port 443, which speaks the same protocol (pushServer).
func throughMozilla(authority string) string {
	if strings.EqualFold(authority, githubSSH) {
		logx.Debug("GitHub's SSH through port 443 target=%s", logx.Target(authority))
		return "ssh.github.com:443"
	}
	if host, ok := pushServer(authority); ok {
		return net.JoinHostPort(host, "443")
	}
	return authority
}

const githubSSH = "github.com:22"

// pushServer reports whether authority is Google's push server, which
// delivers Android's notifications (Firebase Cloud Messaging): mtalk.google.com
// or a backup altN-mtalk.google.com, on its ports 5228-5230 or 443. It returns
// the host in lower case.
func pushServer(authority string) (string, bool) {
	host, port, err := net.SplitHostPort(authority)
	if err != nil {
		return "", false
	}
	switch port {
	case "443", "5228", "5229", "5230":
	default:
		return "", false
	}
	host = strings.ToLower(strings.TrimSuffix(host, "."))
	if host == "mtalk.google.com" {
		return host, true
	}
	n, ok := strings.CutPrefix(host, "alt")
	if !ok {
		return "", false
	}
	n, ok = strings.CutSuffix(n, "-mtalk.google.com")
	if !ok || n == "" || strings.Trim(n, "0123456789") != "" {
		return "", false
	}
	return host, true
}

// SystemDNSPort is DNS over TLS, which Android's Private DNS uses and
// the upstream proxy does not carry; those connections go directly over
// the local network so the system resolver keeps working under the TUN.
const SystemDNSPort = "853"

// Carried reports whether a connection to host:port can go through
// Guardian proxy: one of its ports, GitHub's SSH, or Google's push server
// (throughMozilla).
func Carried(host, port string) bool {
	authority := net.JoinHostPort(host, port)
	if _, ok := pushServer(authority); ok {
		return true
	}
	return PortAllowed(port) || strings.EqualFold(authority, githubSSH)
}
