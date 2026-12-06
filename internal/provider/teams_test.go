package provider

import (
	"context"
	"encoding/json"
	neturl "net/url"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/unitt/unitt/internal/turn"
)

func itoa(v int64) string { return strconv.FormatInt(v, 10) }

func turnCredentialsZero() turn.Credentials { return turn.Credentials{} }

// fakeTeams отвечает как живой сервис и проверяет, что токен каждого шага
// доходит до следующего.
func fakeTeams(t *testing.T, serverNow time.Time, lastReply string) func() teamsPost {
	t.Helper()
	return func() teamsPost {
		return func(_ context.Context, url, _, body string, headers map[string]string) (map[string]any, string, error) {
			form, _ := neturl.ParseQuery(body)
			want := func(got, expected string) {
				t.Helper()
				if got != expected {
					t.Errorf("%s: got %q, want %q", url, got, expected)
				}
			}
			var reply string
			switch {
			case strings.HasSuffix(url, "/auth/guest"):
				reply = `{"status":{"code":20000},"results":{"sn":"x@guest","token":"G"}}`
			case strings.HasSuffix(url, "/startSession"):
				want(form.Get("a"), "G")
				want(form.Get("userSn"), "x@guest")
				reply = `{"response":{"statusCode":200,"data":{"aimsid":"AIM"}}}`
			case strings.HasSuffix(url, "/getAuthToken"):
				want(headers["X-Teams-Aimsid"], "AIM")
				reply = `{"results":{"token":"AUTH"}}`
			case form.Get("method") == "auth.anonymLogin":
				var data map[string]any
				if err := json.Unmarshal([]byte(form.Get("session_data")), &data); err != nil {
					t.Fatal(err)
				}
				if data["auth_token"] != "AUTH" {
					t.Errorf("auth_token = %v", data["auth_token"])
				}
				reply = `{"session_key":"SK"}`
			case form.Get("method") == "vchat.startConversation":
				want(form.Get("session_key"), "SK")
				want(form.Get("anonymToken"), "AUTH")
				reply = lastReply
			default:
				t.Fatalf("unexpected request %s", url)
			}
			var out map[string]any
			if err := json.Unmarshal([]byte(reply), &out); err != nil {
				t.Fatal(err)
			}
			return out, serverNow.UTC().Format("Mon, 02 Jan 2006 15:04:05 GMT"), nil
		}
	}
}

func withTeamsPost(t *testing.T, factory func() teamsPost) {
	t.Helper()
	old := teamsNewPost
	teamsNewPost = factory
	t.Cleanup(func() { teamsNewPost = old })
	resetTeamsCache(t)
}

func resetTeamsCache(t *testing.T) {
	t.Helper()
	teamsMu.Lock()
	teamsCached = turnCredentialsZero()
	teamsCachedAt = time.Time{}
	teamsExpires = time.Time{}
	teamsLastMint = time.Time{}
	teamsMu.Unlock()
}

func TestMintTeamsCredentials(t *testing.T) {
	now := time.Now().Add(-time.Minute)
	expiry := now.Add(6 * time.Hour).Unix()
	turn := `{"turn_server":{"username":"` + itoa(expiry) + `:user","credential":"pass",` +
		`"urls":["turn:turn.example.com:3478?transport=udp","turns:turn.example.com:443"]}}`
	withTeamsPost(t, fakeTeams(t, now, turn))

	creds, err := mintTeams(context.Background())
	if err != nil {
		t.Fatalf("mintTeams: %v", err)
	}
	if creds.Username != itoa(expiry)+":user" || creds.Password != "pass" {
		t.Fatalf("creds = %+v", creds)
	}
	if len(creds.URLs) != 2 || creds.URLs[1] != "turns:turn.example.com:443" {
		t.Fatalf("urls = %v", creds.URLs)
	}
	// Срок — из username и заголовка Date, с запасом 10 минут.
	left := creds.expireAt.Sub(now.Add(-time.Minute))
	if left < 5*time.Hour || left > 7*time.Hour {
		t.Fatalf("expiry left = %v", left)
	}
}

func TestMintTeamsErrorHidesTokens(t *testing.T) {
	withTeamsPost(t, fakeTeams(t, time.Now(), `{"error_code":-3,"error_msg":"bad","secret_token":"S"}`))
	_, err := mintTeams(context.Background())
	if err == nil {
		t.Fatal("ожидалась ошибка")
	}
	if strings.Contains(err.Error(), "S\"") || strings.Contains(err.Error(), "secret_token") {
		t.Fatalf("в ошибке утёк секрет: %v", err)
	}
	if !strings.Contains(err.Error(), "error_code=-3") {
		t.Fatalf("нет кода ошибки: %v", err)
	}
}

func TestTeamsProviderCachesAndSkipsSecondMint(t *testing.T) {
	now := time.Now()
	expiry := now.Add(6 * time.Hour).Unix()
	turn := `{"turn_server":{"username":"` + itoa(expiry) + `:user","credential":"pass","urls":["turn:h:3478"]}}`
	calls := 0
	inner := fakeTeams(t, now, turn)
	withTeamsPost(t, func() teamsPost {
		p := inner()
		return func(ctx context.Context, url, ct, body string, h map[string]string) (map[string]any, string, error) {
			if strings.HasSuffix(url, "/auth/guest") {
				calls++
			}
			return p(ctx, url, ct, body, h)
		}
	})

	p := Teams{}
	if _, err := p.Credentials(context.Background(), Invite{}); err != nil {
		t.Fatalf("первый вызов: %v", err)
	}
	if _, err := p.Credentials(context.Background(), Invite{}); err != nil {
		t.Fatalf("второй вызов: %v", err)
	}
	if calls != 1 {
		t.Fatalf("регистраций гостя = %d, ожидалась 1 (кэш)", calls)
	}
}

func TestTeamsExpiryFallback(t *testing.T) {
	now := time.Now()
	got := teamsExpiry("not-a-unix:user", "", now)
	if d := got.Sub(now); d <= 0 || d > teamsLifetime {
		t.Fatalf("fallback = %v", d)
	}
	// Срок в прошлом — тоже fallback.
	got = teamsExpiry(itoa(now.Add(-time.Hour).Unix())+":u", "", now)
	if d := got.Sub(now); d <= 0 {
		t.Fatalf("прошлый срок дал %v", d)
	}
}

func TestTurnURLsToCredentials(t *testing.T) {
	got := turnURLsToCredentials([]string{"", "turn:a:1", "turns:b:443", "c:3478"})
	want := []string{"turn:a:1", "turns:b:443", "turn:c:3478"}
	if strings.Join(got, "|") != strings.Join(want, "|") {
		t.Fatalf("got %v, want %v", got, want)
	}
}
