package carrier

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/unitt/unitt/internal/config"
	"github.com/unitt/unitt/internal/obfs"
)

// s3Client is a minimal path-style S3 client with SigV4.
type s3Client struct {
	endpoint string
	region   string
	bucket   string
	access   string
	secret   string
	http     *http.Client
}

func newS3(c config.S3Config) (*s3Client, error) {
	if c.Endpoint == "" || c.Bucket == "" || c.AccessKey == "" || c.SecretKey == "" {
		return nil, errors.New("s3: endpoint, bucket and keys are required")
	}
	if c.Region == "" {
		c.Region = "ru-central1"
	}
	return &s3Client{
		endpoint: strings.TrimRight(c.Endpoint, "/"),
		region:   c.Region,
		bucket:   c.Bucket,
		access:   c.AccessKey,
		secret:   c.SecretKey,
		http:     &http.Client{Timeout: 30 * time.Second},
	}, nil
}

func (c *s3Client) do(ctx context.Context, method, key string, query url.Values, body []byte) ([]byte, error) {
	u, err := url.Parse(c.endpoint)
	if err != nil {
		return nil, err
	}
	u.Path = "/" + c.bucket + "/" + strings.TrimLeft(key, "/")
	u.RawQuery = canonicalQuery(query)
	req, err := http.NewRequestWithContext(ctx, method, u.String(), strings.NewReader(string(body)))
	if err != nil {
		return nil, err
	}
	sum := sha256.Sum256(body)
	payloadHash := hex.EncodeToString(sum[:])
	now := time.Now().UTC()
	amzDate := now.Format("20060102T150405Z")
	date := now.Format("20060102")
	req.Header.Set("Host", u.Host)
	req.Header.Set("x-amz-content-sha256", payloadHash)
	req.Header.Set("x-amz-date", amzDate)
	if len(body) > 0 {
		req.Header.Set("Content-Type", "application/octet-stream")
	}
	signed := "host;x-amz-content-sha256;x-amz-date"
	canonicalHeaders := "host:" + u.Host + "\n" +
		"x-amz-content-sha256:" + payloadHash + "\n" +
		"x-amz-date:" + amzDate + "\n"
	canonicalRequest := method + "\n" + u.EscapedPath() + "\n" + u.RawQuery + "\n" +
		canonicalHeaders + "\n" + signed + "\n" + payloadHash
	scope := date + "/" + c.region + "/s3/aws4_request"
	stringToSign := "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n" + sha256Hex([]byte(canonicalRequest))
	k := hmacSHA256([]byte("AWS4"+c.secret), []byte(date))
	k = hmacSHA256(k, []byte(c.region))
	k = hmacSHA256(k, []byte("s3"))
	k = hmacSHA256(k, []byte("aws4_request"))
	sig := hex.EncodeToString(hmacSHA256(k, []byte(stringToSign)))
	req.Header.Set("Authorization", "AWS4-HMAC-SHA256 Credential="+c.access+"/"+scope+
		", SignedHeaders="+signed+", Signature="+sig)
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(io.LimitReader(resp.Body, 16<<20))
	if resp.StatusCode >= 300 {
		return nil, fmt.Errorf("s3 %s %s: %d %s", method, key, resp.StatusCode, clip(string(out), 200))
	}
	return out, nil
}

func (c *s3Client) put(ctx context.Context, key string, data []byte) error {
	_, err := c.do(ctx, http.MethodPut, key, nil, data)
	return err
}

func (c *s3Client) get(ctx context.Context, key string) ([]byte, error) {
	return c.do(ctx, http.MethodGet, key, nil, nil)
}

func (c *s3Client) del(ctx context.Context, key string) error {
	_, err := c.do(ctx, http.MethodDelete, key, nil, nil)
	return err
}

func (c *s3Client) list(ctx context.Context, prefix string) ([]string, error) {
	q := url.Values{}
	q.Set("list-type", "2")
	q.Set("prefix", prefix)
	b, err := c.do(ctx, http.MethodGet, "", q, nil)
	if err != nil {
		return nil, err
	}
	var out struct {
		Contents []struct {
			Key string `xml:"Key"`
		} `xml:"Contents"`
	}
	if err := xml.Unmarshal(b, &out); err != nil {
		return nil, err
	}
	keys := make([]string, 0, len(out.Contents))
	for _, c := range out.Contents {
		keys = append(keys, c.Key)
	}
	sort.Strings(keys)
	return keys, nil
}

func canonicalQuery(q url.Values) string {
	if len(q) == 0 {
		return ""
	}
	keys := make([]string, 0, len(q))
	for k := range q {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var parts []string
	for _, k := range keys {
		for _, v := range q[k] {
			parts = append(parts, url.QueryEscape(k)+"="+url.QueryEscape(v))
		}
	}
	return strings.ReplaceAll(strings.ReplaceAll(strings.Join(parts, "&"), "+", "%20"), "%7E", "~")
}

func sha256Hex(b []byte) string {
	s := sha256.Sum256(b)
	return hex.EncodeToString(s[:])
}

func hmacSHA256(key, data []byte) []byte {
	h := hmac.New(sha256.New, key)
	h.Write(data)
	return h.Sum(nil)
}

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}

type s3Channel struct {
	c       *s3Client
	prefix  string
	session string
	seq     uint32
	wrap    *obfs.Session
	unwrap  *obfs.Session
	mu      sync.Mutex
	closed  chan struct{}
	once    sync.Once
}

func dialS3(ctx context.Context, p config.Profile) (Channel, error) {
	c, err := newS3(p.S3)
	if err != nil {
		return nil, err
	}
	// Кадры лежат в чужом бакете открытым текстом — без пароля нельзя:
	// там же окажется и пароль AUTH. Шифруем тем же obfs, что и остальные carrier.
	if p.Server.Password == "" {
		return nil, errors.New("s3: connection password required (frames are stored encrypted)")
	}
	w, r, err := newObfsPair(p)
	if err != nil {
		return nil, err
	}
	sid := p.S3.SessionID
	if sid == "" {
		var b [6]byte
		_, _ = rand.Read(b[:])
		sid = hex.EncodeToString(b[:])
	}
	prefix := strings.Trim(p.S3.Prefix, "/")
	if prefix == "" {
		prefix = "unitt"
	}
	ch := &s3Channel{
		c:       c,
		prefix:  prefix + "/" + sid,
		session: sid,
		wrap:    w,
		unwrap:  r,
		closed:  make(chan struct{}),
	}
	// Advertise the session so the server can start polling it.
	if err := c.put(ctx, ch.prefix+"/meta.json", []byte(`{"v":1}`)); err != nil {
		return nil, err
	}
	return ch, nil
}

func (s *s3Channel) Send(ctx context.Context, p []byte) error {
	s.mu.Lock()
	s.seq++
	seq := s.seq
	s.mu.Unlock()
	if len(p) > 1<<20 {
		return errors.New("s3: frame too large")
	}
	b, err := s.wrap.Wrap(p)
	if err != nil {
		return err
	}
	return s.c.put(ctx, fmt.Sprintf("%s/c2s/%010d.bin", s.prefix, seq), b)
}

func (s *s3Channel) Recv(ctx context.Context) ([]byte, error) {
	for {
		keys, err := s.c.list(ctx, s.prefix+"/s2c/")
		if err != nil {
			return nil, err
		}
		if len(keys) > 0 {
			b, err := s.c.get(ctx, keys[0])
			if err != nil {
				return nil, err
			}
			_ = s.c.del(context.Background(), keys[0])
			out, err := s.unwrap.Unwrap(b)
			if err != nil {
				// Чужой/битый объект — пропускаем, как в UDP-carrier.
				if errors.Is(err, obfs.ErrAuth) || errors.Is(err, obfs.ErrShort) {
					continue
				}
				return nil, err
			}
			return out, nil
		}
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-s.closed:
			return nil, io.EOF
		case <-time.After(150 * time.Millisecond):
		}
	}
}

func (s *s3Channel) Close() error {
	s.once.Do(func() { close(s.closed) })
	// Best-effort GC собственных объектов, чтобы бакет не рос.
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if keys, err := s.c.list(ctx, s.prefix+"/"); err == nil {
		for _, k := range keys {
			_ = s.c.del(ctx, k)
		}
	}
	return nil
}

// S3Client exposes the minimal object-store operations to the server.
type S3Client = s3Client

func NewS3Client(cfg config.S3Config) (*S3Client, error) { return newS3(cfg) }

func (c *s3Client) Put(ctx context.Context, key string, data []byte) error { return c.put(ctx, key, data) }
func (c *s3Client) Get(ctx context.Context, key string) ([]byte, error)   { return c.get(ctx, key) }
func (c *s3Client) Delete(ctx context.Context, key string) error          { return c.del(ctx, key) }
func (c *s3Client) List(ctx context.Context, prefix string) ([]string, error) {
	return c.list(ctx, prefix)
}

// s3MetaKey is used by the server to bind a session prefix.
func s3MetaKey(prefix, sid string) string {
	return strings.Trim(prefix, "/") + "/" + sid + "/meta.json"
}

var _ = strconv.Itoa
