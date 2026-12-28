package link

import (
	"strings"

	"github.com/framecraft/framecraft/internal/config"
)

var allProtocols = []string{
	config.ProtocolQWDTT,
	config.ProtocolCSQTT,
	config.ProtocolMRTT,
	config.ProtocolWDTTPlus,
	config.ProtocolFreeTurn,
	config.ProtocolOLCRTC,
	config.ProtocolOpenFlux,
	config.ProtocolOpenFluxK,
	config.ProtocolS3Bypass,
	config.ProtocolAIVPN,
	config.ProtocolSSTP,
	config.ProtocolJorey,
	config.ProtocolToTS,
	config.ProtocolDNSTT,
	config.ProtocolVayDNS,
	config.ProtocolSlipstream,
	config.ProtocolMasterDNS,
	config.ProtocolStormDNS,
	config.ProtocolCottenDNS,
	config.ProtocolSoar,
	config.ProtocolSlipnet,
}

var allMethods = []string{
	config.MethodRaw,
	config.MethodDTLS,
	config.MethodWG,
	config.MethodSocks,
	config.MethodWS,
	config.MethodTurn,
	config.MethodS3,
	config.MethodWebRTC,
	config.MethodProbe,
}

var schemeProtocol = map[string]string{
	"qwdtt:":      config.ProtocolQWDTT,
	"wdtt://":     config.ProtocolQWDTT,
	"freeturn://": config.ProtocolFreeTurn,
	"mrtt://":     config.ProtocolMRTT,
	"csqtt://":    config.ProtocolCSQTT,
	"olcrtc://":   config.ProtocolOLCRTC,
	"openflux://": config.ProtocolOpenFlux,
}

var protocolDefaultMethod = map[string]string{
	config.ProtocolQWDTT:      config.MethodRaw,
	config.ProtocolCSQTT:      config.MethodRaw,
	config.ProtocolMRTT:       config.MethodRaw,
	config.ProtocolOLCRTC:     config.MethodTurn,
	config.ProtocolOpenFlux:   config.MethodRaw,
	config.ProtocolOpenFluxK:  config.MethodRaw,
	config.ProtocolWDTTPlus:   config.MethodRaw,
	config.ProtocolFreeTurn:   config.MethodRaw,
	config.ProtocolS3Bypass:   config.MethodRaw,
	config.ProtocolAIVPN:      config.MethodRaw,
	config.ProtocolSSTP:       config.MethodRaw,
	config.ProtocolJorey:      config.MethodRaw,
	config.ProtocolToTS:       config.MethodRaw,
	config.ProtocolDNSTT:      config.MethodRaw,
	config.ProtocolVayDNS:     config.MethodRaw,
	config.ProtocolSlipstream: config.MethodRaw,
	config.ProtocolMasterDNS:  config.MethodRaw,
	config.ProtocolStormDNS:   config.MethodRaw,
	config.ProtocolCottenDNS:  config.MethodRaw,
	config.ProtocolSoar:       config.MethodRaw,
	config.ProtocolSlipnet:    config.MethodRaw,
}

func Protocols() []string { return append([]string(nil), allProtocols...) }

func Methods() []string { return append([]string(nil), allMethods...) }

func NormalizeProtocol(v string) (string, bool) {
	v = strings.ToLower(strings.TrimSpace(v))
	if v == "" {
		return config.ProtocolQWDTT, true
	}
	for _, p := range allProtocols {
		if v == p {
			return p, true
		}
	}
	switch v {
	case "wdtt", "qw":
		return config.ProtocolQWDTT, true
	case "open-flux", "ofx":
		return config.ProtocolOpenFlux, true
	case "olc", "olcrtc":
		return config.ProtocolOLCRTC, true
	}
	return "", false
}

func NormalizeMethod(v string) (string, bool) {
	v = strings.ToLower(strings.TrimSpace(v))
	if v == "" {
		return config.MethodRaw, true
	}
	for _, m := range allMethods {
		if v == m {
			return m, true
		}
	}
	switch v {
	case "wireguard", "udp-wg":
		return config.MethodWG, true
	case "socks5", "direct":
		return config.MethodSocks, true
	case "tls", "websocket", "wss":
		return config.MethodWS, true
	case "webrtc-dc", "datachannel":
		return config.MethodWebRTC, true
	case "https":
		return config.MethodS3, true
	}
	return "", false
}

func DefaultMethod(protocol string) string {
	if m, ok := protocolDefaultMethod[protocol]; ok {
		return m
	}
	return config.MethodRaw
}

func ProtocolForScheme(scheme string) string {
	scheme = strings.ToLower(strings.TrimSpace(scheme))
	if p, ok := schemeProtocol[scheme]; ok {
		return p
	}
	return config.ProtocolQWDTT
}

func ApplyProtocol(p *config.Profile, protocol, method string) {
	if protocol == "" {
		protocol = config.ProtocolQWDTT
	}
	if n, ok := NormalizeProtocol(protocol); ok {
		p.Protocol = n
	} else {
		p.Protocol = config.ProtocolQWDTT
	}
	if method == "" {
		method = DefaultMethod(p.Protocol)
	}
	if m, ok := NormalizeMethod(method); ok {
		p.Method = m
	} else {
		p.Method = DefaultMethod(p.Protocol)
	}
	p.Defaults()
}
