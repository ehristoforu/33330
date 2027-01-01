package wrtc

import (
	"context"
	"encoding/base64"
	"errors"
	"strings"
	"time"

	"github.com/pion/webrtc/v4"
)

func encodeSDP(desc webrtc.SessionDescription) string {
	return base64.StdEncoding.EncodeToString([]byte(desc.SDP))
}

func decodeSDP(sdpType webrtc.SDPType, b64 string) (webrtc.SessionDescription, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil {
		return webrtc.SessionDescription{}, err
	}
	if len(raw) == 0 || len(raw) > maxSDPLen {
		return webrtc.SessionDescription{}, errors.New("wrtc: bad sdp length")
	}
	return webrtc.SessionDescription{Type: sdpType, SDP: string(raw)}, nil
}

func offerLocal(ctx context.Context, pc *webrtc.PeerConnection) (webrtc.SessionDescription, error) {
	offer, err := pc.CreateOffer(nil)
	if err != nil {
		return webrtc.SessionDescription{}, err
	}
	gather := webrtc.GatheringCompletePromise(pc)
	if err := pc.SetLocalDescription(offer); err != nil {
		return webrtc.SessionDescription{}, err
	}
	select {
	case <-gather:
	case <-ctx.Done():
		return webrtc.SessionDescription{}, ctx.Err()
	case <-time.After(openTimeout):
		return webrtc.SessionDescription{}, errors.New("wrtc: ice gather timeout")
	}
	return *pc.LocalDescription(), nil
}

func IsOffer(line string) bool { return strings.HasPrefix(line, sdpPrefix) }

func clip(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
