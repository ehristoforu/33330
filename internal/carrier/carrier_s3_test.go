package carrier

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sort"
	"strings"
	"sync"
	"testing"

	"github.com/framecraft/framecraft/internal/config"
)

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
