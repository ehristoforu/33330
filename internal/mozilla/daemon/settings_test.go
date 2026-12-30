package daemon

import (
	"testing"

	"github.com/framecraft/framecraft/internal/mozilla/config"
)

func TestConfigViewDefaults(t *testing.T) {
	view := configView(config.Default())
	if view.Transport != "h2" {
		t.Fatalf("transport = %q, want h2", view.Transport)
	}
	if view.IPVersion != "auto" {
		t.Fatalf("ip_version = %q, want auto", view.IPVersion)
	}
	if view.UpstreamConnections != 1 || view.MaxConnections != 256 {
		t.Fatalf("connections = %d/%d, want 1/256", view.UpstreamConnections, view.MaxConnections)
	}
	if view.IdleSleepMinutes != 15 {
		t.Fatalf("idle_sleep_minutes = %d, want 15", view.IdleSleepMinutes)
	}
	if view.SwitchThresholdPercent != config.DefaultSwitchThresholdPercent {
		t.Fatalf("switch_threshold_percent = %v, want %v", view.SwitchThresholdPercent, config.DefaultSwitchThresholdPercent)
	}
	if view.GuardianEndpoint != "https://vpn.mozilla.org" {
		t.Fatalf("guardian_endpoint = %q", view.GuardianEndpoint)
	}
	if view.HelloSplit != "auto" {
		t.Fatalf("hello_split = %q, want auto", view.HelloSplit)
	}
	if len(view.DNSServers) != len(config.DefaultDNSServers) {
		t.Fatalf("dns_servers = %v", view.DNSServers)
	}
	if !view.DNSFallbackToSystem {
		t.Fatal("dns_fallback_to_system = false, want true")
	}
}
