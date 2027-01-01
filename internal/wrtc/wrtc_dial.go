package wrtc

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"net"
	"strings"
	"time"

	"github.com/pion/webrtc/v4"
)

func Dial(ctx context.Context, signalAddr string, timeout time.Duration) (*Channel, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	if timeout <= 0 {
		timeout = 20 * time.Second
	}
	srvAddr, err := net.ResolveUDPAddr("udp", signalAddr)
	if err != nil {
		return nil, fmt.Errorf("wrtc resolve: %w", err)
	}
	api, err := newAPI(localOutboundIP(srvAddr))
	if err != nil {
		return nil, err
	}
	pc, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return nil, err
	}
	dc, err := pc.CreateDataChannel(dcLabel, nil)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	ch := newChannel(dc, pc)
	offer, err := offerLocal(ctx, pc)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	d := net.Dialer{Timeout: timeout}
	conn, err := d.DialContext(ctx, "tcp", signalAddr)
	if err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal: %w", err)
	}
	_ = conn.SetDeadline(time.Now().Add(timeout))
	if _, err := fmt.Fprintf(conn, "%s%s\n", sdpPrefix, encodeSDP(offer)); err != nil {
		conn.Close()
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal write: %w", err)
	}
	br := bufio.NewReader(conn)
	line, err := br.ReadString('\n')
	conn.Close()
	if err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal read: %w", err)
	}
	if !strings.HasPrefix(line, sdpPrefix) {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc: unexpected signal reply: %q", clip(line, 60))
	}
	answer, err := decodeSDP(webrtc.SDPTypeAnswer, strings.TrimPrefix(line, sdpPrefix))
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	if err := pc.SetRemoteDescription(answer); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc answer: %w", err)
	}
	if err := ch.waitOpen(ctx); err != nil {
		_ = pc.Close()
		return nil, err
	}
	return ch, nil
}

func Accept(ctx context.Context, conn net.Conn) (*Channel, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(openTimeout))
	br := bufio.NewReader(conn)
	line, err := br.ReadString('\n')
	if err != nil {
		return nil, fmt.Errorf("wrtc signal read: %w", err)
	}
	if !strings.HasPrefix(line, sdpPrefix) {
		return nil, fmt.Errorf("wrtc: not an sdp offer: %q", clip(line, 60))
	}
	offer, err := decodeSDP(webrtc.SDPTypeOffer, strings.TrimPrefix(line, sdpPrefix))
	if err != nil {
		return nil, err
	}
	var localIP string
	if host, _, err := net.SplitHostPort(conn.LocalAddr().String()); err == nil {
		localIP = host
	}
	api, err := newAPI(localIP)
	if err != nil {
		return nil, err
	}
	pc, err := api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return nil, err
	}
	dcCh := make(chan *webrtc.DataChannel, 1)
	pc.OnDataChannel(func(dc *webrtc.DataChannel) {
		select {
		case dcCh <- dc:
		default:
		}
	})
	if err := pc.SetRemoteDescription(offer); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc offer: %w", err)
	}
	answer, err := pc.CreateAnswer(nil)
	if err != nil {
		_ = pc.Close()
		return nil, err
	}
	gather := webrtc.GatheringCompletePromise(pc)
	if err := pc.SetLocalDescription(answer); err != nil {
		_ = pc.Close()
		return nil, err
	}
	select {
	case <-gather:
	case <-ctx.Done():
		_ = pc.Close()
		return nil, ctx.Err()
	case <-time.After(openTimeout):
		_ = pc.Close()
		return nil, errors.New("wrtc: ice gather timeout")
	}
	if _, err := fmt.Fprintf(conn, "%s%s\n", sdpPrefix, encodeSDP(*pc.LocalDescription())); err != nil {
		_ = pc.Close()
		return nil, fmt.Errorf("wrtc signal write: %w", err)
	}
	select {
	case dc := <-dcCh:
		ch := newChannel(dc, pc)
		if err := ch.waitOpen(ctx); err != nil {
			_ = pc.Close()
			return nil, err
		}
		return ch, nil
	case <-ctx.Done():
		_ = pc.Close()
		return nil, ctx.Err()
	case <-time.After(openTimeout):
		_ = pc.Close()
		return nil, errors.New("wrtc: no datachannel")
	}
}
