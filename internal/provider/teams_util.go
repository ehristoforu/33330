package provider

import (
	"net/http"
	"strconv"
	"strings"
	"time"
)

func turnURLsToCredentials(urls []string) []string {
	var out []string
	for _, u := range urls {
		u = strings.TrimSpace(u)
		if u == "" {
			continue
		}
		if !strings.HasPrefix(u, "turn:") && !strings.HasPrefix(u, "turns:") {
			u = "turn:" + u
		}
		out = append(out, u)
	}
	return out
}

func teamsExpiry(username, serverDate string, now time.Time) time.Time {
	fallback := now.Add(teamsLifetime - time.Minute)
	head, _, _ := strings.Cut(username, ":")
	unix, err := strconv.ParseInt(head, 10, 64)
	if err != nil {
		return fallback
	}
	serverNow := now
	if t, err := http.ParseTime(serverDate); err == nil {
		serverNow = t
	}
	left := time.Unix(unix, 0).Sub(serverNow) - teamsExpiryMargin
	if left <= 0 || left > 48*time.Hour {
		return fallback
	}
	return now.Add(left)
}

func teamsFind(node any, key string) any {
	switch v := node.(type) {
	case map[string]any:
		if found, ok := v[key]; ok && found != nil && found != "" {
			return found
		}
		for _, child := range v {
			if found := teamsFind(child, key); found != nil {
				return found
			}
		}
	case []any:
		for _, child := range v {
			if found := teamsFind(child, key); found != nil {
				return found
			}
		}
	}
	return nil
}

func teamsErrorSummary(resp map[string]any) string {
	var parts []string
	for _, key := range []string{"error_code", "error_msg", "code", "statusCode", "statusText", "reason"} {
		switch v := teamsFind(resp, key).(type) {
		case string:
			parts = append(parts, key+"="+truncate(v, 120))
		case float64:
			parts = append(parts, key+"="+strconv.FormatInt(int64(v), 10))
		}
	}
	if len(parts) == 0 {
		return "без кода ошибки"
	}
	return strings.Join(parts, ", ")
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}
