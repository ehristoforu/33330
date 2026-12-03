//go:build linux

package server

import (
	"fmt"
	"net"
	"os/exec"
	"strings"
)

// SetupNAT configures forwarding and masquerading for the tunnel subnet.
func SetupNAT(tunName, subnet string) error {
	_, ipnet, err := net.ParseCIDR(subnet)
	if err != nil {
		return err
	}
	gw := nextIP(ipnet.IP, 1)
	ones, _ := ipnet.Mask.Size()
	if err := run("ip", "addr", "add", fmt.Sprintf("%s/%d", gw, ones), "dev", tunName); err != nil {
		// EEXIST is fine on restart.
		if !strings.Contains(err.Error(), "File exists") {
			return err
		}
	}
	if err := run("ip", "link", "set", tunName, "up"); err != nil {
		return err
	}
	iface := defaultIface()
	_ = run("sysctl", "-w", "net.ipv4.ip_forward=1")
	_ = run("sysctl", "-w", "net.ipv4.tcp_mtu_probing=1")
	if run("iptables", "-t", "nat", "-C", "POSTROUTING", "-s", subnet, "-o", iface, "-j", "MASQUERADE") != nil {
		if err := run("iptables", "-t", "nat", "-A", "POSTROUTING", "-s", subnet, "-o", iface, "-j", "MASQUERADE"); err != nil {
			return err
		}
	}
	if run("iptables", "-C", "FORWARD", "-i", tunName, "-j", "ACCEPT") != nil {
		_ = run("iptables", "-A", "FORWARD", "-i", tunName, "-j", "ACCEPT")
	}
	if run("iptables", "-C", "FORWARD", "-o", tunName, "-m", "state", "--state", "RELATED,ESTABLISHED", "-j", "ACCEPT") != nil {
		_ = run("iptables", "-A", "FORWARD", "-o", tunName, "-m", "state", "--state", "RELATED,ESTABLISHED", "-j", "ACCEPT")
	}
	_ = run("iptables", "-t", "mangle", "-A", "FORWARD", "-p", "tcp", "--tcp-flags", "SYN,RST", "SYN", "-j", "TCPMSS", "--clamp-mss-to-pmtu")
	return nil
}

func TeardownNAT(tunName, subnet string) {
	iface := defaultIface()
	_ = run("iptables", "-t", "nat", "-D", "POSTROUTING", "-s", subnet, "-o", iface, "-j", "MASQUERADE")
	_ = run("iptables", "-D", "FORWARD", "-i", tunName, "-j", "ACCEPT")
	_ = run("iptables", "-D", "FORWARD", "-o", tunName, "-m", "state", "--state", "RELATED,ESTABLISHED", "-j", "ACCEPT")
	_ = run("ip", "link", "del", tunName)
}

func run(name string, args ...string) error {
	out, err := exec.Command(name, args...).CombinedOutput()
	if err != nil {
		return fmt.Errorf("%s %s: %w: %s", name, strings.Join(args, " "), err, strings.TrimSpace(string(out)))
	}
	return nil
}

func defaultIface() string {
	out, err := exec.Command("sh", "-c", "ip route show default | awk '{print $5; exit}'").Output()
	if err != nil {
		return "eth0"
	}
	s := strings.TrimSpace(string(out))
	if s == "" {
		return "eth0"
	}
	return s
}

func nextIP(ip net.IP, n int) net.IP {
	v := ipToUint(ip.To4()) + uint32(n)
	return uintToIP(v)
}
