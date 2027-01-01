package provider

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/turn"
)

func TestOKAndVKHelpers(t *testing.T) {
	if _, err := (VK{}).Credentials(context.Background(), Invite{}); !errors.Is(err, ErrNeedAccount) {
		t.Fatalf("VK empty token error = %v", err)
	}
	if _, err := (VKAnon{}).Credentials(context.Background(), Invite{}); err == nil {
		t.Fatal("VKAnon empty invite accepted")
	}
	if _, err := (OK{}).Credentials(context.Background(), Invite{}); err == nil {
		t.Fatal("OK empty invite accepted")
	}

	if got := okAPIError(nil); got != "" {
		t.Fatalf("okAPIError(nil) = %q", got)
	}
	if got := okAPIError(map[string]any{"error": map[string]any{"error_code": 5, "error_msg": "bad"}}); got != "5 bad" {
		t.Fatalf("okAPIError nested = %q", got)
	}
	if got := okAPIError(map[string]any{"error_code": 7, "error_msg": "warn"}); got != "7 warn" {
		t.Fatalf("okAPIError top = %q", got)
	}
	if got := okAPIError(map[string]any{"ok": true}); got != "" {
		t.Fatalf("okAPIError normal = %q", got)
	}

	if got := sanitizeName("  ", "default"); got != "default" {
		t.Fatalf("sanitizeName blank = %q", got)
	}
	long := strings.Repeat("x", 50)
	if got := sanitizeName(long, "default"); len(got) != 40 {
		t.Fatalf("sanitizeName long len = %d", len(got))
	}
	if got := clip("abcdef", 3); got != "abc" {
		t.Fatalf("clip = %q", got)
	}
	if got := extractAttr(`<div data-x="hello">`, "data-x"); got != "hello" {
		t.Fatalf("extractAttr double = %q", got)
	}
	if got := extractAttr(`<div data-x='single'>`, "data-x"); got != "single" {
		t.Fatalf("extractAttr single = %q", got)
	}
	if got := extractAttr(`<div data-x=bare>`, "data-x"); got != "" {
		t.Fatalf("extractAttr bare = %q", got)
	}
	if got := extractAttr(`<div>`, "data-x"); got != "" {
		t.Fatalf("extractAttr missing = %q", got)
	}
	input := `&quot;&#34;&#39;&amp;&lt;&gt;&#x2F;&nbsp;`
	want := `""'&<>/ `
	if got := htmlUnescape(input); got != want {
		t.Fatalf("htmlUnescape = %q, want %q", got, want)
	}
}

func TestVKCacheInvalidate(t *testing.T) {
	vkCredCache.Lock()
	vkCredCache.key = ""
	vkCredCache.val = turn.Credentials{}
	vkCredCache.exp = time.Time{}
	vkCredCache.Unlock()
	t.Cleanup(func() {
		vkCredCache.Lock()
		vkCredCache.key = ""
		vkCredCache.val = turn.Credentials{}
		vkCredCache.exp = time.Time{}
		vkCredCache.Unlock()
	})

	inv := Invite{Provider: "vk", Raw: "https://vk.com/call/join/abc", VKToken: "tok", DeviceID: "dev"}
	creds := turn.Credentials{Username: "u", Password: "p", URLs: []string{"turn:1.2.3.4:3478"}}
	vkCredCache.put(inv, creds)
	if got, ok := vkCredCache.get(inv); !ok || got.Username != "u" {
		t.Fatalf("cache get = %+v, %v", got, ok)
	}
	other := inv
	other.VKToken = "other"
	if _, ok := vkCredCache.get(other); ok {
		t.Fatal("cache matched different token")
	}
	VKInvalidate(other)
	if _, ok := vkCredCache.get(inv); !ok {
		t.Fatal("invalidate for other token cleared entry")
	}
	VKInvalidate(inv)
	if _, ok := vkCredCache.get(inv); ok {
		t.Fatal("invalidate did not clear entry")
	}
}
