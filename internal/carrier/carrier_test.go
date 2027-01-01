package carrier

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"strings"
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
