package provider

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"

	"github.com/unitt/unitt/internal/turn"
)

// Jitsi obtains ICE servers through XEP-0215 over BOSH. Public deployments
// often refuse anonymous TURN, in which case the manual TURN fields in the
// profile are used.
type Jitsi struct{}

func (Jitsi) Name() string { return "jitsi" }

func (Jitsi) Credentials(ctx context.Context, inv Invite) (turn.Credentials, error) {
	if len(inv.TurnURLs) > 0 && inv.TurnUser != "" {
		return turn.Credentials{
			Username: inv.TurnUser,
			Password: inv.TurnPass,
			URLs:     inv.TurnURLs,
		}, nil
	}
	room := inv.JitsiRoom
	if room == "" {
		room = inv.Raw
	}
	host, roomName, err := parseJitsi(room)
	if err != nil {
		return turn.Credentials{}, err
	}
	// Some deployments embed ICE config in the room page. Try it first.
	if c, err := jitsiFromPage(ctx, host, roomName); err == nil {
		return c, nil
	}
	b, err := newBOSH(host, roomName)
	if err != nil {
		return turn.Credentials{}, err
	}
	defer b.close()
	if err := b.login(ctx); err != nil {
		return turn.Credentials{}, fmt.Errorf("jitsi: login: %w", err)
	}
	items, err := b.items(ctx, host)
	if err != nil {
		return turn.Credentials{}, err
	}
	candidates := []string{}
	for _, it := range items {
		if strings.Contains(strings.ToLower(it.jid), "turn") || strings.EqualFold(it.name, "turn") {
			candidates = append(candidates, it.jid)
		}
	}
	if len(candidates) == 0 {
		for _, it := range items {
			candidates = append(candidates, it.jid)
		}
	}
	for _, jid := range candidates {
		c, err := b.discoverTURN(ctx, jid)
		if err == nil {
			return c, nil
		}
	}
	return turn.Credentials{}, fmt.Errorf("jitsi: no TURN via XEP-0215 for %s", host)
}

type jitsiItem struct{ jid, name string }

func parseJitsi(raw string) (host, room string, err error) {
	raw = strings.TrimSpace(raw)
	if !strings.Contains(raw, "://") {
		parts := strings.SplitN(raw, "/", 2)
		if len(parts) != 2 || parts[0] == "" || parts[1] == "" {
			return "", "", errors.New("jitsi: use host/room")
		}
		return parts[0], parts[1], nil
	}
	u, err := url.Parse(raw)
	if err != nil {
		return "", "", err
	}
	if u.Host == "" {
		return "", "", errors.New("jitsi: bad url")
	}
	room = strings.Trim(u.Path, "/")
	if room == "" {
		return "", "", errors.New("jitsi: no room")
	}
	if i := strings.Index(room, "/"); i > 0 {
		room = room[:i]
	}
	return u.Host, room, nil
}

var iceRe = regexp.MustCompile(`(?s)"iceServers"\s*:\s*(\[[^\]]*\])`)

func jitsiFromPage(ctx context.Context, host, room string) (turn.Credentials, error) {
	req, _ := http.NewRequestWithContext(ctx, http.MethodGet, "https://"+host+"/"+room, nil)
	resp, err := do(req)
	if err != nil {
		return turn.Credentials{}, err
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	m := iceRe.FindSubmatch(b)
	if len(m) != 2 {
		return turn.Credentials{}, ErrNoTURN
	}
	var arr []map[string]any
	if err := jsonUnmarshal(m[1], &arr); err != nil {
		return turn.Credentials{}, err
	}
	for _, e := range arr {
		if c, err := ParseTurn(e); err == nil {
			return c, nil
		}
	}
	return turn.Credentials{}, ErrNoTURN
}

type boshConn struct {
	base    string
	host    string
	sid     string
	rid     int
	mu      sync.Mutex
	client  *http.Client
	attribs map[string]string
}

func newBOSH(host, room string) (*boshConn, error) {
	return &boshConn{
		base:    "https://" + host + "/http-bind",
		host:    host,
		rid:     100000 + len(room),
		client:  &http.Client{},
		attribs: map[string]string{"room": room},
	}, nil
}

func (b *boshConn) nextRID() int { b.rid++; return b.rid }

func (b *boshConn) post(ctx context.Context, inner string) (string, error) {
	b.mu.Lock()
	rid := b.nextRID()
	b.mu.Unlock()
	body := fmt.Sprintf(`<body rid='%d' xmlns='http://jabber.org/protocol/httpbind' to='%s' xml:lang='en' wait='60' hold='1' content='text/xml; charset=utf-8' ver='1.6' xmpp:version='1.0' xmlns:xmpp='urn:xmpp:xbosh'`, rid, xmlEscape(b.host))
	if b.sid != "" {
		body += fmt.Sprintf(` sid='%s'`, b.sid)
	}
	body += ">" + inner + "</body>"
	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, b.base, strings.NewReader(body))
	req.Header.Set("Content-Type", "text/xml; charset=utf-8")
	req.Header.Set("Accept", "text/xml")
	resp, err := b.client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	p, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	s := string(p)
	if b.sid == "" {
		if m := regexp.MustCompile(`sid=['"]([^'"]+)`).FindStringSubmatch(s); len(m) == 2 {
			b.sid = m[1]
		} else {
			return s, errors.New("bosh: no sid")
		}
	}
	if strings.Contains(s, "type='terminate'") || strings.Contains(s, `type="terminate"`) {
		return s, errors.New("bosh: terminated")
	}
	return s, nil
}

func (b *boshConn) login(ctx context.Context) error {
	if _, err := b.post(ctx, ""); err != nil {
		return err
	}
	if _, err := b.post(ctx, `<auth xmlns='urn:ietf:params:xml:ns:xmpp-sasl' mechanism='ANONYMOUS'/>`); err != nil {
		return err
	}
	if _, err := b.post(ctx, `<restart xmlns='urn:ietf:params:xml:ns:xmpp-sasl'/>`); err != nil {
		return err
	}
	if _, err := b.post(ctx, `<iq type='set' id='bind1'><bind xmlns='urn:ietf:params:xml:ns:xmpp-bind'><resource>unitt</resource></bind></iq>`); err != nil {
		return err
	}
	return nil
}

func (b *boshConn) items(ctx context.Context, host string) ([]jitsiItem, error) {
	s, err := b.post(ctx, fmt.Sprintf(`<iq type='get' id='d1' to='%s'><query xmlns='http://jabber.org/protocol/disco#items'/></iq>`, xmlEscape(host)))
	if err != nil {
		return nil, err
	}
	re := regexp.MustCompile(`<item[^>]*jid=['"]([^'"]+)['"](?:[^>]*name=['"]([^'"]*)['"])?`)
	var out []jitsiItem
	for _, m := range re.FindAllStringSubmatch(s, -1) {
		out = append(out, jitsiItem{jid: m[1], name: m[2]})
	}
	return out, nil
}

func (b *boshConn) discoverTURN(ctx context.Context, jid string) (turn.Credentials, error) {
	s, err := b.post(ctx, fmt.Sprintf(`<iq type='get' id='t1' to='%s'><services xmlns='urn:xmpp:extdisco:2'/></iq>`, xmlEscape(jid)))
	if err != nil {
		return turn.Credentials{}, err
	}
	svc := regexp.MustCompile(`<service([^>]+)/?>`)
	attr := regexp.MustCompile(`([a-zA-Z]+)=['"]([^'"]*)['"]`)
	for _, m := range svc.FindAllStringSubmatch(s, -1) {
		kv := map[string]string{}
		for _, a := range attr.FindAllStringSubmatch(m[1], -1) {
			kv[a[1]] = a[2]
		}
		typ := kv["type"]
		host := kv["host"]
		if host == "" {
			continue
		}
		port := kv["port"]
		if port == "" {
			if strings.HasPrefix(typ, "turns") {
				port = "5349"
			} else {
				port = "3478"
			}
		}
		proto := "udp"
		if strings.HasPrefix(typ, "turns") {
			proto = "tls"
		}
		if _, err := strconv.Atoi(port); err != nil {
			continue
		}
		u := fmt.Sprintf("%s:%s?transport=%s", host, port, proto)
		if strings.HasPrefix(typ, "turns") {
			u = "turns:" + host + ":" + port
		} else {
			u = "turn:" + host + ":" + port + "?transport=" + proto
		}
		c := turn.Credentials{
			Username: kv["username"],
			Password: kv["password"],
			URLs:     []string{u},
		}
		if c.Username != "" || kv["type"] == "stun" {
			return c, nil
		}
	}
	return turn.Credentials{}, ErrNoTURN
}

func (b *boshConn) close() {
	ctx := context.Background()
	_, _ = b.post(ctx, "")
}

func xmlEscape(s string) string {
	r := strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", "'", "&apos;", `"`, "&quot;")
	return r.Replace(s)
}
