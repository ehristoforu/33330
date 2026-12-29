package provider

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"regexp"
	"strings"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/turn"
)

func TestRegistryAndManualProvider(t *testing.T) {
	reg := NewRegistry()
	for _, name := range []string{"vk", "vk-anon", "vk-teams", "ok", "max", "jitsi", "manual"} {
		p, ok := reg.Get(name)
		if !ok || p.Name() != name {
			t.Fatalf("Get(%q) = %v, %v", name, p, ok)
		}
	}
	if p, ok := reg.Get("VK"); !ok || p.Name() != "vk" {
		t.Fatalf("case-insensitive lookup failed: %v %v", p, ok)
	}
	if _, ok := reg.Get("unknown"); ok {
		t.Fatal("unknown provider found")
	}
	if _, err := reg.Credentials(context.Background(), Invite{Provider: "unknown"}); err == nil {
		t.Fatal("unknown provider credentials succeeded")
	}

	creds, err := reg.Credentials(context.Background(), Invite{
		Provider: "manual",
		TurnURLs: []string{" turn:1.2.3.4:3478 ", "", "turns:turn.example:443"},
		TurnUser: "user",
		TurnPass: "pass",
	})
	if err != nil {
		t.Fatal(err)
	}
	if creds.Username != "user" || creds.Password != "pass" ||
		strings.Join(creds.URLs, ",") != "turn:1.2.3.4:3478,turns:turn.example:443" {
		t.Fatalf("manual credentials = %+v", creds)
	}

	rawCreds, err := Manual{}.Credentials(context.Background(), Invite{
		Raw: "1.2.3.4, host.example:3478;turn:5.6.7.8:3478",
	})
	if err != nil {
		t.Fatal(err)
	}
	want := "turn:1.2.3.4:3478,turn:host.example:3478,turn:5.6.7.8:3478"
	if got := strings.Join(rawCreds.URLs, ","); got != want {
		t.Fatalf("raw manual urls = %q, want %q", got, want)
	}
	if _, err := (Manual{}).Credentials(context.Background(), Invite{}); err == nil {
		t.Fatal("empty manual invite accepted")
	}
}

func TestParseTurn(t *testing.T) {
	cases := []any{
		map[string]any{"turn_server": map[string]any{"username": "u", "credential": "p", "urls": []any{"turn:a:1", "turns:b:443"}}},
		map[string]any{"turn_servers": []any{map[string]any{"user": "u", "pass": "p", "url": "turn:a:1"}}},
		map[string]any{"iceServers": []any{map[string]any{"username": "u", "password": "p", "urls": "turn:a:1"}}},
		map[string]any{"username": "u", "credential": "p", "urls": []any{"turn:a:1"}},
		[]any{
			map[string]any{"bad": true},
			map[string]any{"username": "u", "credential": "p", "urls": []any{"turn:a:1"}},
		},
	}
	for i, input := range cases {
		creds, err := ParseTurn(input)
		if err != nil {
			t.Fatalf("case %d: %v", i, err)
		}
		if creds.Username != "u" || creds.Password != "p" || len(creds.URLs) == 0 || creds.URLs[0] != "turn:a:1" {
			t.Fatalf("case %d: creds = %+v", i, creds)
		}
	}
	for _, input := range []any{nil, "text", map[string]any{"username": "u"}, map[string]any{"username": "u", "credential": "p"}} {
		if _, err := ParseTurn(input); !errors.Is(err, ErrNoTURN) {
			t.Fatalf("ParseTurn(%v) error = %v, want ErrNoTURN", input, err)
		}
	}
	if got := firstString(map[string]any{"user": "fallback", "username": ""}, "username", "user"); got != "fallback" {
		t.Fatalf("firstString = %q", got)
	}
	if got := firstString(map[string]any{"username": 42}, "username"); got != "" {
		t.Fatalf("non-string firstString = %q", got)
	}
}

func TestInviteNormalization(t *testing.T) {
	vkCases := map[string]string{
		"https://vk.com/call/join/ABCDEF?x=1":   "ABCDEF",
		"'https://vk.ru/call/join/abc#frag'":    "abc",
		"  https://vk.com/call/join/a/b/  ":     "a/b",
		"[\"https://vk.com/call/join/quoted\"]": "quoted",
		" plain/ ":                              "plain",
		"":                                      "",
	}
	for in, want := range vkCases {
		if got := normalizeVKInvite(in); got != want {
			t.Fatalf("normalizeVKInvite(%q) = %q, want %q", in, got, want)
		}
	}
	if got := normalizeOKInvite("https://ok.ru/joincall/token123?foo=1"); got != "token123" {
		t.Fatalf("normalizeOKInvite url = %q", got)
	}
	if got := normalizeOKInvite(" token/ "); got != "token" {
		t.Fatalf("normalizeOKInvite bare = %q", got)
	}
	hashes := splitVKInvites("https://vk.com/call/join/a, https://vk.ru/call/join/b?x=1;c")
	if strings.Join(hashes, "|") != "a|b|c" {
		t.Fatalf("splitVKInvites = %v", hashes)
	}
	if got := inviteURL("abc"); got != "https://vk.com/call/join/abc" {
		t.Fatalf("inviteURL bare = %q", got)
	}
	if got := inviteURL("https://vk.com/call/join/abc"); got != "https://vk.com/call/join/abc" {
		t.Fatalf("inviteURL full = %q", got)
	}
	if got := inviteURL("  "); got != "" {
		t.Fatalf("inviteURL empty = %q", got)
	}
	if got := okEndpointFromVK("https://calls.okcdn.ru/"); got != "https://calls.okcdn.ru/fb.do" {
		t.Fatalf("okEndpointFromVK = %q", got)
	}
	if got := okEndpointFromVK("http://calls.okcdn.ru/fb.do"); got != "" {
		t.Fatalf("okEndpointFromVK http = %q", got)
	}
	if got := okEndpointFromVK("https://evilok.ru/fb.do"); got != "" {
		t.Fatalf("okEndpointFromVK evil = %q", got)
	}
}

func resetInjected(t *testing.T) {
	t.Helper()
	clear := func() {
		injected.Lock()
		injected.byLink = make(map[string]injectedCreds)
		injected.Unlock()
	}
	clear()
	t.Cleanup(clear)
}

func TestInjectTurnCreds(t *testing.T) {
	resetInjected(t)
	InjectTurnCreds("", "u", "p", []string{"turn:a:1"})
	InjectTurnCreds("link", "", "p", []string{"turn:a:1"})
	InjectTurnCreds("link", "u", "", []string{"turn:a:1"})
	InjectTurnCreds("link", "u", "p", nil)
	if _, ok := injectedGet("link"); ok {
		t.Fatal("invalid injection accepted")
	}

	InjectTurnCreds("  key1  ", "user", "pass", []string{"turn:1.2.3.4:3478"})
	creds, ok := injectedGet("key1")
	if !ok || creds.Username != "user" || creds.Password != "pass" ||
		len(creds.URLs) != 1 || creds.URLs[0] != "turn:1.2.3.4:3478" {
		t.Fatalf("injected = %+v, ok=%v", creds, ok)
	}
	if got, ok := waitInjected(context.Background(), "key1", time.Second); !ok || got.Username != "user" {
		t.Fatalf("waitInjected existing = %+v, %v", got, ok)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Millisecond)
	defer cancel()
	if _, ok := waitInjected(ctx, "missing", time.Second); ok {
		t.Fatal("waitInjected missing returned true")
	}

	payload, _ := json.Marshal(map[string]any{
		"u": "line-user", "p": "line-pass", "urls": []string{"turn:5.6.7.8:3478"},
	})
	HandleStdinLine("TURN_CREDS|stdin-key|" + base64.StdEncoding.EncodeToString(payload))
	creds, ok = injectedGet("stdin-key")
	if !ok || creds.Username != "line-user" || creds.Password != "line-pass" {
		t.Fatalf("stdin injected = %+v, ok=%v", creds, ok)
	}
	HandleStdinLine("TURN_CREDS|broken|%%%")
	HandleStdinLine("TURN_CREDS|error:test")
	HandleStdinLine("OTHER|key|payload")
	if _, ok := injectedGet("broken"); ok {
		t.Fatal("malformed stdin line injected credentials")
	}
}

func TestJitsiHelpers(t *testing.T) {
	cases := []struct {
		raw  string
		host string
		room string
		ok   bool
	}{
		{"meet.example/room123", "meet.example", "room123", true},
		{"https://meet.example/room123/extra", "meet.example", "room123", true},
		{"https://meet.example/", "", "", false},
		{"hostonly", "", "", false},
		{"https:///room", "", "", false},
		{"", "", "", false},
	}
	for _, tc := range cases {
		host, room, err := parseJitsi(tc.raw)
		if tc.ok && (err != nil || host != tc.host || room != tc.room) {
			t.Fatalf("parseJitsi(%q) = %q, %q, %v", tc.raw, host, room, err)
		}
		if !tc.ok && err == nil {
			t.Fatalf("parseJitsi(%q) succeeded", tc.raw)
		}
	}

	creds, err := Jitsi{}.Credentials(context.Background(), Invite{
		TurnURLs: []string{"turn:manual:3478"}, TurnUser: "u", TurnPass: "p",
	})
	if err != nil || creds.Username != "u" || creds.Password != "p" || len(creds.URLs) != 1 {
		t.Fatalf("jitsi manual creds = %+v, %v", creds, err)
	}
	if _, err := (Jitsi{}).Credentials(context.Background(), Invite{}); err == nil {
		t.Fatal("empty Jitsi invite accepted")
	}

	b, err := newBOSH("meet.example", "room")
	if err != nil {
		t.Fatal(err)
	}
	if b.base != "https://meet.example/http-bind" || b.attribs["room"] != "room" {
		t.Fatalf("newBOSH = %+v", b)
	}
	if first, second := b.nextRID(), b.nextRID(); second != first+1 {
		t.Fatalf("nextRID = %d then %d", first, second)
	}
	if got := xmlEscape(`a&<>'"`); got != "a&amp;&lt;&gt;&apos;&quot;" {
		t.Fatalf("xmlEscape = %q", got)
	}
}

func TestMAXHelpers(t *testing.T) {
	if _, err := (MAX{}).Credentials(context.Background(), Invite{}); !errors.Is(err, ErrNeedAccount) {
		t.Fatalf("MAX empty token error = %v", err)
	}
	if _, err := (MAX{}).Credentials(context.Background(), Invite{MAXToken: "tok"}); err == nil {
		t.Fatal("MAX empty group accepted")
	}
	uuidRe := regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$`)
	for i := 0; i < 10; i++ {
		if got := uuidv4(); !uuidRe.MatchString(got) {
			t.Fatalf("uuidv4 = %q", got)
		}
	}
	if got := conversationID(map[string]any{"conversationId": "direct"}); got != "direct" {
		t.Fatalf("conversationID direct = %q", got)
	}
	if got := conversationID(map[string]any{"response": map[string]any{"conversation_id": "nested"}}); got != "nested" {
		t.Fatalf("conversationID nested = %q", got)
	}
	if got := conversationID(map[string]any{}); got != "" {
		t.Fatalf("conversationID empty = %q", got)
	}
}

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
