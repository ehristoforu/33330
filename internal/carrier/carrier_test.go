package carrier

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/obfs"
)

func TestPlannedWorkers(t *testing.T) {
	cases := []struct {
		profile config.Profile
		want    int
	}{
		{config.Profile{}, 1},
		{config.Profile{Workers: -5}, 1},
		{config.Profile{Workers: 100}, 32},
		{config.Profile{Workers: 12, AuthMode: "hashes"}, 12},
		{config.Profile{Workers: 9, AuthMode: "account", Invite: "a"}, 4},
		{config.Profile{Workers: 9, AuthMode: "account", Invite: "a,b"}, 8},
		{config.Profile{Workers: 40, AuthMode: "account", Invite: "a;b c\nd"}, 16},
		{config.Profile{Workers: 40, AuthMode: "account", Invite: "a b"}, 8},
	}
	for i, tc := range cases {
		if got := PlannedWorkers(tc.profile); got != tc.want {
			t.Fatalf("case %d: PlannedWorkers = %d, want %d", i, got, tc.want)
		}
	}
}

func TestPeerPort(t *testing.T) {
	base := config.Profile{Server: config.Server{Port: 56000, RawPort: 56009}}
	if got := PeerPort(base); got != 56000 {
		t.Fatalf("socks peer port = %d", got)
	}
	if got := PeerPort(config.Profile{Mode: config.ModeRaw, Server: config.Server{Port: 56000, RawPort: 56009}}); got != 56009 {
		t.Fatalf("raw peer port = %d", got)
	}
	if got := PeerPort(config.Profile{Carrier: config.CarrierDirect, Server: config.Server{Port: 56000, RawPort: 56009}}); got != 56009 {
		t.Fatalf("direct peer port = %d", got)
	}
	if got := PeerPort(config.Profile{Mode: config.ModeRaw, Server: config.Server{Port: 56000}}); got != 56000 {
		t.Fatalf("raw peer port without raw = %d", got)
	}
}

func TestSplitInvites(t *testing.T) {
	got := splitInvites("a,b;c d\ne\tf")
	want := []string{"a", "b", "c", "d", "e", "f"}
	if strings.Join(got, "|") != strings.Join(want, "|") {
		t.Fatalf("splitInvites = %v", got)
	}
	if got := splitInvites("  ,; \n"); len(got) != 0 {
		t.Fatalf("empty splitInvites = %v", got)
	}
}

func TestChunkSize(t *testing.T) {
	cases := map[int]int{
		0: 1, 1: 1, 100: 1, 101: 3, 300: 3, 301: 8, 700: 8, 701: 24,
		1100: 24, 1101: 64, 65535: 64,
	}
	for n, want := range cases {
		if got := chunkSize(n); got != want {
			t.Fatalf("chunkSize(%d) = %d, want %d", n, got, want)
		}
	}
}

func TestClassifiers(t *testing.T) {
	for _, msg := range []string{"quota exceeded", "486 busy", "err 486"} {
		if !isQuotaErr(errors.New(msg)) {
			t.Fatalf("isQuotaErr(%q) = false", msg)
		}
	}
	if isQuotaErr(nil) || isQuotaErr(errors.New("timeout")) {
		t.Fatal("unexpected quota classification")
	}
	for _, msg := range []string{"HTTP 401", "Unauthorized", "unauthorized peer"} {
		if !isAuthFailure(errors.New(msg)) {
			t.Fatalf("isAuthFailure(%q) = false", msg)
		}
	}
	if isAuthFailure(nil) || isAuthFailure(errors.New("timeout")) {
		t.Fatal("unexpected auth classification")
	}
}

func TestNewObfsPairRoundTrip(t *testing.T) {
	for _, mode := range []string{"", obfs.ModeChacha, obfs.ModeSRTP} {
		p := config.Profile{Obfs: mode, Server: config.Server{Password: "secret"}, WrapSalt: "csqtt"}
		w, r, err := newObfsPair(p)
		if err != nil {
			t.Fatalf("mode %q: %v", mode, err)
		}
		msg := []byte("carrier payload")
		pkt, err := w.Wrap(msg)
		if err != nil {
			t.Fatalf("mode %q wrap: %v", mode, err)
		}
		got, err := r.Unwrap(pkt)
		if err != nil {
			t.Fatalf("mode %q unwrap: %v", mode, err)
		}
		if !bytes.Equal(got, msg) {
			t.Fatalf("mode %q: got %q", mode, got)
		}
	}
	if got := firstMode(""); got != obfs.ModeChacha {
		t.Fatalf("firstMode empty = %q", got)
	}
	if got := firstMode(obfs.ModeSRTP); got != obfs.ModeSRTP {
		t.Fatalf("firstMode srtp = %q", got)
	}
}

func TestStreamConnFraming(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	defer server.Close()
	tx := &streamConn{conn: client}
	rx := &streamConn{conn: server}
	gotCh := make(chan []byte, 1)
	errCh := make(chan error, 1)
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()
		b, err := rx.Recv(ctx)
		if err != nil {
			errCh <- err
			return
		}
		gotCh <- b
	}()
	msg := []byte("hello carrier")
	if err := tx.Send(context.Background(), msg); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-errCh:
		t.Fatal(err)
	case got := <-gotCh:
		if !bytes.Equal(got, msg) {
			t.Fatalf("got %q", got)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("stream recv timeout")
	}
}

func TestRoomChannelEncodeDecode(t *testing.T) {
	payload := []byte("room payload")
	for _, kind := range []string{
		config.CarrierBoards, config.CarrierYadocs, config.CarrierVolga, config.CarrierMailru, config.CarrierAvito, "other",
	} {
		ch := &roomChannel{kind: kind}
		encoded, err := ch.encode(payload)
		if err != nil {
			t.Fatalf("%s encode: %v", kind, err)
		}
		got := ch.decode(encoded)
		if !bytes.Equal(got, payload) {
			t.Fatalf("%s decoded %q from %s", kind, got, encoded)
		}
	}

	cupsCh := &roomChannel{kind: config.CarrierCups}
	encoded, err := cupsCh.encode(payload)
	if err != nil {
		t.Fatal(err)
	}
	var envelope struct {
		Method string `json:"method"`
		Params struct {
			Row    int64 `json:"row"`
			Column int64 `json:"column"`
		} `json:"params"`
	}
	if err := json.Unmarshal(encoded, &envelope); err != nil {
		t.Fatal(err)
	}
	if envelope.Method != "shared_editor_change_cursors" || envelope.Params.Row == 0 {
		t.Fatalf("unexpected cups envelope: %s", encoded)
	}
	decoded := cupsCh.decode([]byte(fmt.Sprintf(`{"row":%d,"column":%d}`, envelope.Params.Row, envelope.Params.Column)))
	if !bytes.Equal(decoded, unCups(envelope.Params.Row, envelope.Params.Column)) {
		t.Fatalf("cups decode = %x", decoded)
	}

	if got := (&roomChannel{kind: "other"}).decode([]byte(`not-json`)); got != nil {
		t.Fatalf("invalid room message decoded as %q", got)
	}
	if got := b64d("!!!"); got != nil {
		t.Fatalf("invalid base64 decoded as %q", got)
	}
	if got := b64d(base64.RawURLEncoding.EncodeToString(payload)); !bytes.Equal(got, payload) {
		t.Fatalf("raw url base64 decoded as %q", got)
	}
}

func TestCupsRoundTrip(t *testing.T) {
	data := []byte{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11}
	row, col := cups(data)
	if got := unCups(row, col); !bytes.Equal(got, data) {
		t.Fatalf("cups roundtrip = %x, want %x", got, data)
	}
	if r, c := cups(nil); r != 0 || c != 0 {
		t.Fatalf("empty cups = %d/%d", r, c)
	}
}

func TestS3Helpers(t *testing.T) {
	if _, err := newS3(config.S3Config{}); err == nil {
		t.Fatal("empty s3 config accepted")
	}
	c, err := newS3(config.S3Config{
		Endpoint: "https://s3.example/", Bucket: "b", AccessKey: "a", SecretKey: "s",
	})
	if err != nil {
		t.Fatal(err)
	}
	if c.endpoint != "https://s3.example" || c.region != "ru-central1" {
		t.Fatalf("s3 client = %+v", c)
	}

	q := url.Values{"b": {"2", "1"}, "a": {"x y"}}
	if got := canonicalQuery(q); got != "a=x%20y&b=2&b=1" {
		t.Fatalf("canonicalQuery = %q", got)
	}
	if got := canonicalQuery(nil); got != "" {
		t.Fatalf("empty canonicalQuery = %q", got)
	}
	if got := sha256Hex([]byte("abc")); got != "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" {
		t.Fatalf("sha256Hex = %q", got)
	}
	if got := hmacSHA256([]byte("key"), []byte("The quick brown fox jumps over the lazy dog")); got == nil || len(got) != 32 {
		t.Fatalf("hmac length = %d", len(got))
	}
	if got := clip("abcdef", 3); got != "abc" {
		t.Fatalf("clip = %q", got)
	}
	if got := clip("abc", 10); got != "abc" {
		t.Fatalf("clip short = %q", got)
	}
	if got := s3MetaKey("/pre/", "sid"); got != "pre/sid/meta.json" {
		t.Fatalf("s3MetaKey = %q", got)
	}
}

func TestS3ClientOperations(t *testing.T) {
	var mu sync.Mutex
	store := map[string][]byte{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") == "" || !strings.HasPrefix(r.Header.Get("Authorization"), "AWS4-HMAC-SHA256 ") {
			http.Error(w, "missing signature", http.StatusForbidden)
			return
		}
		if r.Header.Get("x-amz-content-sha256") == "" || r.Header.Get("x-amz-date") == "" {
			http.Error(w, "missing headers", http.StatusBadRequest)
			return
		}
		mu.Lock()
		defer mu.Unlock()
		if r.Method == http.MethodGet && r.URL.Query().Get("list-type") == "2" {
			prefix := r.URL.Query().Get("prefix")
			var keys []string
			for k := range store {
				if strings.HasPrefix(k, "/b/"+prefix) || prefix == "" && strings.HasPrefix(k, "/b/") {
					keys = append(keys, strings.TrimPrefix(k, "/b/"))
				}
			}
			sort.Sort(sort.Reverse(sort.StringSlice(keys)))
			var body strings.Builder
			body.WriteString("<ListBucketResult>")
			for _, k := range keys {
				body.WriteString("<Contents><Key>" + k + "</Key></Contents>")
			}
			body.WriteString("</ListBucketResult>")
			_, _ = io.WriteString(w, body.String())
			return
		}
		switch r.Method {
		case http.MethodPut:
			data, _ := io.ReadAll(r.Body)
			store[r.URL.Path] = data
			w.WriteHeader(http.StatusOK)
		case http.MethodGet:
			data, ok := store[r.URL.Path]
			if !ok {
				http.NotFound(w, r)
				return
			}
			_, _ = w.Write(data)
		case http.MethodDelete:
			delete(store, r.URL.Path)
			w.WriteHeader(http.StatusNoContent)
		default:
			http.Error(w, "method", http.StatusMethodNotAllowed)
		}
	}))
	defer server.Close()

	client, err := NewS3Client(config.S3Config{
		Endpoint: server.URL + "/", Bucket: "b", AccessKey: "access", SecretKey: "secret",
	})
	if err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	if err := client.Put(ctx, "dir/a.txt", []byte("alpha")); err != nil {
		t.Fatal(err)
	}
	if err := client.Put(ctx, "dir/b.txt", []byte("beta")); err != nil {
		t.Fatal(err)
	}
	data, err := client.Get(ctx, "dir/a.txt")
	if err != nil || string(data) != "alpha" {
		t.Fatalf("get = %q, %v", data, err)
	}
	keys, err := client.List(ctx, "dir/")
	if err != nil {
		t.Fatal(err)
	}
	if len(keys) != 2 || keys[0] != "dir/a.txt" || keys[1] != "dir/b.txt" {
		t.Fatalf("list = %v", keys)
	}
	if err := client.Delete(ctx, "dir/a.txt"); err != nil {
		t.Fatal(err)
	}
	if _, err := client.Get(ctx, "dir/a.txt"); err == nil {
		t.Fatal("deleted object still readable")
	}
	if _, err := client.Get(ctx, "missing"); err == nil {
		t.Fatal("missing object returned no error")
	}
}
