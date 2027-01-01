package baseengine

import "strings"

func hostMatches(hosts []string, host string) bool {
	if len(hosts) == 0 {
		return true
	}
	if host == "" {
		return false
	}
	h := strings.ToLower(strings.TrimSuffix(host, "."))
	for _, d := range hosts {
		if h == d || strings.HasSuffix(h, "."+d) {
			return true
		}
	}
	return false
}
