package main

import (
	"regexp"
	"strings"
	"testing"
)

func TestSplitHostPort(t *testing.T) {
	cases := []struct {
		in   string
		host string
		port int
	}{
		{"", "", 56000},
		{"  ", "", 56000},
		{"example.com", "example.com", 56000},
		{"example.com:443", "example.com", 443},
		{"  example.com:8443  ", "example.com", 8443},
		{"[2001:db8::1]:9443", "[2001:db8::1]", 9443},
		{"example.com:0", "example.com:0", 56000},
		{"example.com:bad", "example.com:bad", 56000},
	}
	for _, tc := range cases {
		host, port := splitHostPort(tc.in)
		if host != tc.host || port != tc.port {
			t.Fatalf("splitHostPort(%q) = %q, %d, want %q, %d", tc.in, host, port, tc.host, tc.port)
		}
	}
}

func TestSmallHelpers(t *testing.T) {
	if got := nonEmpty("", "fallback"); got != "fallback" {
		t.Fatalf("nonEmpty empty = %q", got)
	}
	if got := nonEmpty("   ", "fallback"); got != "fallback" {
		t.Fatalf("nonEmpty blank = %q", got)
	}
	if got := nonEmpty(" value ", "fallback"); got != " value " {
		t.Fatalf("nonEmpty value = %q", got)
	}
	if got := boolText(true, "yes", "no"); got != "yes" {
		t.Fatalf("boolText true = %q", got)
	}
	if got := boolText(false, "yes", "no"); got != "no" {
		t.Fatalf("boolText false = %q", got)
	}
	if got := first("", "x", "y"); got != "x" {
		t.Fatalf("first = %q", got)
	}
	if got := first("", ""); got != "" {
		t.Fatalf("first empty = %q", got)
	}
	got := splitCSV(" a, ,b ,c ")
	if strings.Join(got, "|") != "a|b|c" {
		t.Fatalf("splitCSV = %v", got)
	}
	if got := splitCSV(""); len(got) != 0 {
		t.Fatalf("splitCSV empty = %v", got)
	}
}

func TestDeviceIDOr(t *testing.T) {
	if got := deviceIDOr("explicit"); got != "explicit" {
		t.Fatalf("deviceIDOr explicit = %q", got)
	}
	t.Setenv("FRAMECRAFT_DEVICE_ID", "from-env")
	if got := deviceIDOr(""); got != "from-env" {
		t.Fatalf("deviceIDOr env = %q", got)
	}
	t.Setenv("FRAMECRAFT_DEVICE_ID", "")
	got := deviceIDOr("")
	if !regexp.MustCompile(`^dev-[0-9a-f]+$`).MatchString(got) {
		t.Fatalf("deviceIDOr generated = %q", got)
	}
}
