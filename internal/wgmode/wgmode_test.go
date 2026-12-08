package wgmode

import (
	"context"
	"crypto/tls"
	"strings"
	"testing"
	"time"

	"github.com/pion/dtls/v3"

	"github.com/unitt/unitt/internal/carrier"
)

// memPipe is an in-memory duplex carrier.Channel pair.
type memPipe struct {
	toPeer   chan []byte
	fromPeer chan []byte
}

func newMemPipe() (a, b *memPipe) {
	ab := make(chan []byte, 64)
	ba := make(chan []byte, 64)
	return &memPipe{toPeer: ab, fromPeer: ba}, &memPipe{toPeer: ba, fromPeer: ab}
}

func (m *memPipe) Send(ctx context.Context, p []byte) error {
	select {
	case m.toPeer <- append([]byte(nil), p...):
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (m *memPipe) Recv(ctx context.Context) ([]byte, error) {
	select {
	case b := <-m.fromPeer:
		return b, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func (m *memPipe) Close() error { return nil }

var _ carrier.Channel = (*memPipe)(nil)

const testINI = `[Interface]
PrivateKey = yAnzE1y3Z4y3Z4y3Z4y3Z4y3Z4y3Z4y3Z4y3U=
Address = 10.77.0.5/32
DNS = 1.1.1.1, 1.0.0.1
MTU = 1280

[Peer]
PublicKey = xAnzE1y3Z4y3Z4y3Z4y3Z4y3Z4y3Z4y3Z4y3U=
AllowedIPs = 0.0.0.0/0
Endpoint = 127.0.0.1:9000
PersistentKeepalive = 25
`

func TestFetchConfigLoopback(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	cert, err := SelfSignedServerCert()
	if err != nil {
		t.Fatal(err)
	}
	_ = cert

	clientEnd, serverEnd := newMemPipe()

	// Fake qWDTT classic server: DTLS accept, read GETCONF, answer ini.
	srvDone := make(chan error, 1)
	go func() {
		srvEnd2 := newChanConn(serverEnd)
		srvDTLS, err := dtls.Server(srvEnd2, srvEnd2.RemoteAddr(), &dtls.Config{
			Certificates:         []tls.Certificate{mustCert(t)},
			ExtendedMasterSecret: dtls.RequireExtendedMasterSecret,
			CipherSuites:         []dtls.CipherSuiteID{dtls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
		})
		if err != nil {
			srvDone <- err
			return
		}
		defer srvDTLS.Close()
		buf := make([]byte, 4096)
		_ = srvDTLS.SetReadDeadline(time.Now().Add(15 * time.Second))
		n, err := srvDTLS.Read(buf)
		if err != nil {
			srvDone <- err
			return
		}
		if !strings.HasPrefix(string(buf[:n]), "GETCONF:9000|dev1|pw1") {
			srvDone <- errBadHello(string(buf[:n]))
			return
		}
		_, err = srvDTLS.Write([]byte(testINI))
		srvDone <- err
	}()

	ini, dtlsConn, err := FetchConfig(ctx, clientEnd, "dev1", "pw1")
	if err != nil {
		t.Fatalf("fetch: %v", err)
	}
	defer dtlsConn.Close()
	if !strings.Contains(ini, "PrivateKey") {
		t.Fatalf("bad ini: %q", ini)
	}
	cfg, err := ParseWGConfig(ini)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.Address != "10.77.0.5/32" || cfg.MTU != 1280 || cfg.PeerPublic == "" || cfg.PrivateKey == "" {
		t.Fatalf("bad parse: %+v", cfg)
	}
	if err := <-srvDone; err != nil {
		t.Fatalf("server: %v", err)
	}
}

func mustCert(t *testing.T) tls.Certificate {
	t.Helper()
	c, err := SelfSignedServerCert()
	if err != nil {
		t.Fatal(err)
	}
	return c
}

type helloErr string

func (e helloErr) Error() string { return "bad hello: " + string(e) }

func errBadHello(s string) error { return helloErr(s) }

func TestKeyToHex(t *testing.T) {
	hexKey, err := keyToHex("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")
	if err != nil {
		t.Fatal(err)
	}
	if len(hexKey) != 64 {
		t.Fatalf("hex length %d", len(hexKey))
	}
	if _, err := keyToHex("not-base64!!"); err == nil {
		t.Fatal("garbage key accepted")
	}
}

func TestParseJunkParams(t *testing.T) {
	c, err := ParseWGConfig("[Interface]\nPrivateKey = a\nAddress = 172.16.0.2/32\nJc = 6\nJmin = 10\nJmax = 50\n[Peer]\nPublicKey = b")
	if err != nil {
		t.Fatal(err)
	}
	if c.Awg["jc"] != "6" || c.Awg["jmin"] != "10" || c.Awg["jmax"] != "50" {
		t.Fatalf("junk = %v", c.Awg)
	}
}

func TestParseAwgKeys(t *testing.T) {
	ini := `[Interface]
PrivateKey = a
Address = 172.16.0.2/32
Jc = 4
Jmin = 40
Jmax = 70
S1 = 0
S2 = 0
H1 = 5
H2 = 6
I1 = <b 0x1234>
RekeyAfterTime = 100-120
RandomTrailers = off
DisableCookies = on
[Peer]
PublicKey = b
PersistentKeepalive = 25-35
Endpoint = h:1
`
	c, err := ParseWGConfig(ini)
	if err != nil {
		t.Fatal(err)
	}
	want := map[string]string{
		"jc": "4", "jmin": "40", "jmax": "70", "s1": "0", "s2": "0",
		"h1": "5", "h2": "6", "i1": "<b 0x1234>",
		"rekey_after_time": "100-120",
		"random_trailers":  "false",
		"disable_cookies":  "true",
	}
	for k, v := range want {
		if c.Awg[k] != v {
			t.Fatalf("%s = %q, want %q (%v)", k, c.Awg[k], v, c.Awg)
		}
	}
	if c.Keepalive != 25 {
		t.Fatalf("keepalive = %d", c.Keepalive)
	}
}
