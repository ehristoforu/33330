package wrtc

import (
	"context"
	"testing"
	"time"

	"github.com/pion/webrtc/v4"
)

// Loopback: два PeerConnection в одном процессе через in-memory сигналинг.
func TestDataChannelLoopback(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	api, err := newAPI("127.0.0.1")
	if err != nil {
		t.Fatal(err)
	}
	serverPC, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		t.Fatal(err)
	}
	defer serverPC.Close()
	serverCh := make(chan *Channel, 1)
	serverPC.OnDataChannel(func(dc *webrtc.DataChannel) {
		select {
		case serverCh <- newChannel(dc, serverPC):
		default:
		}
	})

	clientPC, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		t.Fatal(err)
	}
	defer clientPC.Close()
	dc, err := clientPC.CreateDataChannel(dcLabel, nil)
	if err != nil {
		t.Fatal(err)
	}
	client := newChannel(dc, clientPC)

	offer, err := offerLocal(ctx, clientPC)
	if err != nil {
		t.Fatal(err)
	}
	if err := serverPC.SetRemoteDescription(offer); err != nil {
		t.Fatal(err)
	}
	answer, err := serverPC.CreateAnswer(nil)
	if err != nil {
		t.Fatal(err)
	}
	gather := webrtc.GatheringCompletePromise(serverPC)
	if err := serverPC.SetLocalDescription(answer); err != nil {
		t.Fatal(err)
	}
	select {
	case <-gather:
	case <-ctx.Done():
		t.Fatal("server gather timeout")
	}
	if err := clientPC.SetRemoteDescription(*serverPC.LocalDescription()); err != nil {
		t.Fatal(err)
	}
	var server *Channel
	select {
	case server = <-serverCh:
	case <-ctx.Done():
		t.Fatal("no datachannel on server")
	}
	if err := client.waitOpen(ctx); err != nil {
		t.Fatal(err)
	}
	if err := server.waitOpen(ctx); err != nil {
		t.Fatal(err)
	}

	payload := []byte("hello wrtc raw ip packet.....")
	if err := client.Send(ctx, payload); err != nil {
		t.Fatal(err)
	}
	rctx, rcancel := context.WithTimeout(ctx, 10*time.Second)
	defer rcancel()
	got, err := server.Recv(rctx)
	if err != nil {
		t.Fatal(err)
	}
	if string(got) != string(payload) {
		t.Fatalf("echo mismatch: %q", got)
	}
	if err := server.Send(ctx, payload); err != nil {
		t.Fatal(err)
	}
	back, err := client.Recv(rctx)
	if err != nil {
		t.Fatal(err)
	}
	if string(back) != string(payload) {
		t.Fatalf("reverse mismatch: %q", back)
	}
}
