package warpscan

import (
	"math/rand"
	"net"
	"sort"
	"strconv"
	"strings"
)

func buildHosts(endpoints []string, rng *rand.Rand) []string {
	seen := make(map[string]struct{})
	out := make([]string, 0, len(wgPoolsV4)*hostsPerSubnet+len(endpoints))
	add := func(host string) {
		if host == "" {
			return
		}
		if _, exists := seen[host]; exists {
			return
		}
		seen[host] = struct{}{}
		out = append(out, host)
	}
	for _, prefix := range wgPoolsV4 {
		bits := make([]int, 256)
		for i := range bits {
			bits[i] = i
		}
		rng.Shuffle(len(bits), func(i, j int) { bits[i], bits[j] = bits[j], bits[i] })
		for i := 0; i < hostsPerSubnet && i < len(bits); i++ {
			add(prefix + strconv.Itoa(bits[i]))
		}
	}
	for _, endpoint := range endpoints {
		host, _, ok := splitEndpoint(endpoint)
		if !ok {
			continue
		}
		if ip := net.ParseIP(host); ip != nil && ip.To4() != nil {
			add(host)
		}
	}
	return out
}

func splitEndpoint(raw string) (string, int, bool) {
	endpoint := strings.TrimSpace(raw)
	if endpoint == "" || strings.ContainsAny(endpoint, " \t\r\n") {
		return "", 0, false
	}
	host, portRaw, err := net.SplitHostPort(endpoint)
	if err != nil {
		return "", 0, false
	}
	port, err := strconv.Atoi(portRaw)
	if err != nil || port < 1 || port > 65535 {
		return "", 0, false
	}
	host = strings.TrimSpace(host)
	if host == "" {
		return "", 0, false
	}
	return host, port, true
}

func sortResults(results []Result) {
	sort.Slice(results, func(i, j int) bool {
		if results[i].LossPercent != results[j].LossPercent {
			return results[i].LossPercent < results[j].LossPercent
		}
		if results[i].AvgRttMs != results[j].AvgRttMs {
			return results[i].AvgRttMs < results[j].AvgRttMs
		}
		return results[i].Endpoint < results[j].Endpoint
	})
}

func sampleHosts(hosts []string, count int, rng *rand.Rand) []string {
	if count <= 0 || count >= len(hosts) {
		return append([]string(nil), hosts...)
	}
	indices := rng.Perm(len(hosts))[:count]
	out := make([]string, 0, count)
	for _, index := range indices {
		out = append(out, hosts[index])
	}
	return out
}
