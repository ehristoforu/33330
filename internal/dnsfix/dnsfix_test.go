package dnsfix

import (
	"net"
	"reflect"
	"testing"
)

func TestNormalize(t *testing.T) {
	cases := []struct {
		in   []string
		want []string
	}{
		{[]string{"8.8.8.8"}, []string{"8.8.8.8:53"}},
		{[]string{"1.1.1.1:5353"}, []string{"1.1.1.1:5353"}},
		{[]string{"[2001:db8::1]"}, []string{"[2001:db8::1]:53"}},
		{[]string{"[2001:db8::1]:5353"}, []string{"[2001:db8::1]:5353"}},
		{[]string{"2001:db8::1"}, []string{"[2001:db8::1]:53"}},
		{[]string{"", "  ", " 9.9.9.9 "}, []string{"9.9.9.9:53"}},
	}
	for _, tc := range cases {
		if got := normalize(tc.in); !reflect.DeepEqual(got, tc.want) {
			t.Fatalf("normalize(%v) = %v, want %v", tc.in, got, tc.want)
		}
	}
}

func TestAddressPredicates(t *testing.T) {
	loopback := []string{"127.0.0.1", "127.0.0.1:53", "[127.0.0.1]:53", "localhost:53", "::1", "[::1]:53"}
	for _, s := range loopback {
		if !isLoopback(s) {
			t.Fatalf("isLoopback(%q) = false", s)
		}
	}
	for _, s := range []string{"1.1.1.1:53", "[2001:db8::1]:53", "localhost.example:53"} {
		if isLoopback(s) {
			t.Fatalf("isLoopback(%q) = true", s)
		}
	}
	vpn := []string{"198.18.0.1", "198.18.0.1:53", "[198.18.1.2]:53"}
	for _, s := range vpn {
		if !isLocalVpn(s) {
			t.Fatalf("isLocalVpn(%q) = false", s)
		}
	}
	for _, s := range []string{"198.19.0.1:53", "1.1.1.1:53", "2001:db8::1:53"} {
		if isLocalVpn(s) {
			t.Fatalf("isLocalVpn(%q) = true", s)
		}
	}
}

func TestInstallReplacesDefaultResolver(t *testing.T) {
	old := net.DefaultResolver
	t.Cleanup(func() { net.DefaultResolver = old })
	Install([]string{"127.0.0.1", "1.1.1.1", "198.18.0.1", "1.1.1.1"})
	if net.DefaultResolver == old {
		t.Fatal("Install did not replace resolver")
	}
	if !net.DefaultResolver.PreferGo {
		t.Fatal("resolver does not prefer Go")
	}
}
