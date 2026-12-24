package baseengine

import "net/netip"

type L3Action string

const (
	L3DPI    L3Action = "dpi"
	L3Direct L3Action = "direct"
	L3Warp   L3Action = "warp"
	L3Block  L3Action = "block"
)

func l3ActionFromRule(action string) L3Action {
	switch action {
	case "direct":
		return L3Direct
	case "warp":
		return L3Warp
	case "block":
		return L3Block
	default:
		return L3DPI
	}
}

func (e *Engine) decideL3(host string, ip netip.Addr, port int, payload []byte, udp bool) L3Action {
	if action, ok := e.domainRuleAction(host); ok {
		return l3ActionFromRule(action)
	}
	if action, ok := e.domainRuleForIP(ip); ok {
		return l3ActionFromRule(action)
	}
	warp := e.warpRouter()
	if warp == nil {
		return L3DPI
	}
	target := targetAddr{IP: ip, Port: port}
	switch warp.routeFor(target, host) {
	case routeBypass:
		return L3Direct
	case routeWarp:
		if warp.dialer == nil {
			return L3DPI
		}
		return L3Warp
	}
	if udp && warp.dialer != nil && isStaticWarpSplitUDP(ip, port, payload) {
		return L3Warp
	}
	return L3DPI
}
