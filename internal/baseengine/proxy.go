package baseengine

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"syscall"
	"time"
)

type targetAddr struct {
	Host       string
	IP         netip.Addr
	Port       int
	VirtualDNS bool
}

func (t targetAddr) dialHost() string {
	if t.IP.IsValid() {
		return t.IP.Unmap().String()
	}
	if t.Host != "" {
		return t.Host
	}
	return ""
}

func (t targetAddr) effectiveIP() netip.Addr {
	if t.IP.IsValid() {
		return t.IP.Unmap()
	}
	if addr, err := netip.ParseAddr(t.Host); err == nil {
		return addr.Unmap()
	}
	return netip.Addr{}
}

func (e *Engine) dialTCP(parent context.Context, g *Group, target targetAddr) (*net.TCPConn, error) {
	host := target.dialHost()
	if host == "" {
		return nil, errors.New("empty target host")
	}
	if !e.cfg.Resolve {
		if _, err := netip.ParseAddr(host); err != nil {
			return nil, errors.New("domain resolve disabled")
		}
	}
	ctx, cancel := context.WithTimeout(e.ctx, 12*time.Second)
	defer cancel()
	if parent != nil {
		go func() {
			select {
			case <-parent.Done():
				cancel()
			case <-ctx.Done():
			}
		}()
	}
	port := target.Port
	if port <= 0 || port > 65535 {
		return nil, errors.New("invalid port")
	}
	ipKey := target.effectiveIP()
	dialer := net.Dialer{
		Timeout:   10 * time.Second,
		KeepAlive: 30 * time.Second,
	}
	if e.cfg.BindIP != "" {
		if ip := net.ParseIP(e.cfg.BindIP); ip != nil {
			dialer.LocalAddr = &net.TCPAddr{IP: ip}
		}
	}
	if g != nil {
		dialer.Control = func(network, address string, c syscall.RawConn) error {
			var ctlErr error
			if err := c.Control(func(fd uintptr) {
				configureSocket(int(fd), g)
			}); err != nil {
				ctlErr = err
			}
			return ctlErr
		}
	}
	conn, err := dialer.DialContext(ctx, "tcp", net.JoinHostPort(host, strconv.Itoa(port)))
	if err != nil {
		var ne net.Error
		if g != nil && e.deadIPs != nil && errors.As(err, &ne) && ne.Timeout() {
			if e.deadIPs.noteSynTimeout(ipKey, time.Now()) {
				e.logLimited("deadip", "Маршрут: IP %s в карантине после SYN-таймаутов", ipKey)
			}
		}
		return nil, err
	}
	tcp, ok := conn.(*net.TCPConn)
	if !ok {
		_ = conn.Close()
		return nil, errors.New("unexpected tcp conn type")
	}
	_ = tcp.SetNoDelay(true)
	_ = tcp.SetKeepAlive(true)
	_ = tcp.SetKeepAlivePeriod(30 * time.Second)
	applyPostConnectTuning(tcp, g, port)
	if g != nil && e.deadIPs != nil {
		e.deadIPs.markOK(ipKey, time.Now())
	}
	return tcp, nil
}

func (e *Engine) proxyConn(client net.Conn, target targetAddr) {
	if !e.acquire() {
		_ = client.Close()
		return
	}
	defer e.release()
	if target.VirtualDNS && target.Port == 53 {
		e.proxyDNSTCP(client)
		return
	}
	e.stats.tcpConn()
	defer e.stats.tcpDone()
	initial, hasData, err := readInitial(client, e.cfg.BufSize)
	if err != nil {
		_ = client.Close()
		return
	}
	if !hasData {
		remote, derr := e.dialTCP(nil, nil, target)
		if derr != nil {
			_ = client.Close()
			return
		}
		e.relay(client, remote, nil, nil)
		return
	}
	var info ProtoInfo
	analyze(initial, &info)
	host := normalizeHost(extractHost(initial))
	if host == "" {
		host = normalizeHost(target.Host)
	}
	if !target.IP.IsValid() && target.Host != "" {
		h := normalizeHost(target.Host)
		if parsed, perr := netip.ParseAddr(h); perr == nil {
			target.IP = parsed.Unmap()
		} else if e.dns != nil && h != "localhost" && !strings.HasSuffix(h, ".local") {
			if ips := e.dns.resolveHostIPv4(h); len(ips) > 0 {
				target.IP = ips[0]
			}
		}
	}
	if e.dns != nil && shouldResolveCleanVideo(host, target.effectiveIP(), e.youtubeProxyIP()) {
		if ips := e.dns.resolveHostIPv4(host); len(ips) > 0 {
			target.IP = ips[0]
		}
	}
	ruleAction, hasRule := e.domainRuleAction(host)
	if !hasRule && host == "" {
		ruleAction, hasRule = e.domainRuleForIP(target.effectiveIP())
	}
	if hasRule {
		switch ruleAction {
		case "block":
			e.recordFlow(host, target, "tcp", "block", -1)
			_ = client.Close()
			return
		case "direct":
			e.recordFlow(host, target, "tcp", "direct-rule", -1)
			e.relayPlain(client, target, initial)
			return
		case "warp":
			if e.tryWarpTCP(client, target, initial) {
				e.recordFlow(host, target, "tcp", "warp-rule", -1)
				return
			}
		}
	}
	if warp := e.warpRouter(); warp != nil {
		decision := warp.routeFor(target, host)
		if decision == routeBypass {
			e.recordFlow(host, target, "tcp", "direct-bypass", -1)
			if host != "" {
				e.logLimited("directbypass", "маршрутизация: напрямую · %s", host)
			}
			e.relayPlain(client, target, initial)
			return
		}
		if decision == routeWarp {
			if host != "" && warp.routeHost(host) == routeWarp {
				warp.rememberWarpIP(target.effectiveIP())
			}
			if e.tryWarpTCP(client, target, initial) {
				e.recordFlow(host, target, "tcp", "warp", -1)
				return
			}
		}
	}
	tried := make(map[int]bool)
	failure := 0
	usedDirect := false
	validate := isTLSClientHello(initial) || isHTTPRequest(initial)
	if target.Port == 443 && e.isDeadCDNIP(target.effectiveIP()) {
		e.recordFlow(host, target, "tcp", "deadcdn", -1)
		_ = client.Close()
		return
	}
	if validate && e.raceConnect(client, target, initial, host) {
		return
	}
	for {
		g := e.selectTCPGroup(target.effectiveIP(), target.Port, initial, host, tried, failure)
		if g == nil {
			if usedDirect {
				_ = client.Close()
				return
			}
			usedDirect = true
			e.recordFlow(host, target, "tcp", "direct", -1)
			if failure != 0 {
				e.logLimited("direct", "Маршрут: группы исчерпаны, прямое соединение · %s:%d", host, target.Port)
			}
			remote, derr := e.dialTCP(nil, nil, target)
			if derr != nil {
				proxyTarget := e.isYouTubeProxyTarget(target.effectiveIP())
				e.markMediaFailure(host, target)
				if !proxyTarget {
					e.markDeadCDN(host)
				}
				if isYouTubeEcosystem(host) {
					e.triggerYouTubeRescue()
				}
				if isAISmartDNSDomain(host) {
					e.markAIProxyDead(target.effectiveIP())
				}
				_ = client.Close()
				return
			}
			if werr := writeRaw(remote, initial); werr != nil {
				_ = remote.Close()
				_ = client.Close()
				return
			}
			var directPrefix []byte
			if validate {
				var detect int
				directPrefix, detect, _ = e.readServerPrefix(remote, initial, nil)
				if detect != 0 {
					proxyTarget := e.isYouTubeProxyTarget(target.effectiveIP())
					e.markMediaFailure(host, target)
					if !proxyTarget {
						e.markDeadCDN(host)
					}
					if isYouTubeEcosystem(host) {
						e.triggerYouTubeRescue()
					}
					_ = remote.Close()
					_ = client.Close()
					return
				}
			}
			e.relay(client, remote, directPrefix, nil)
			return
		}
		if g.RST {
			_ = client.Close()
			return
		}
		tried[g.ID] = true
		e.stats.groupCall(g.ID)
		remote, derr := e.dialTCP(nil, g, target)
		if derr != nil {
			e.stats.groupFail(g.ID)
			e.stats.cascadeFail()
			e.demoteGroup(g.ID)
			e.logLimited("gconn", "Маршрут: группа #%d не соединилась · %s:%d · %v", g.ID, host, target.Port, derr)
			failure = DetectConn
			continue
		}
		var attemptInfo ProtoInfo
		if serr := e.sendInitial(remote, initial, g, &attemptInfo, target.effectiveIP()); serr != nil {
			_ = remote.Close()
			e.stats.groupFail(g.ID)
			e.stats.cascadeFail()
			e.demoteGroup(g.ID)
			e.logLimited("gsend", "Маршрут: группа #%d ошибка отправки · %s:%d · %v", g.ID, host, target.Port, serr)
			failure = DetectConn
			continue
		}
		var prefix []byte
		if validate {
			var detect int
			prefix, detect, _ = e.readServerPrefix(remote, initial, g)
			if detect != 0 {
				if e.deadIPs != nil {
					ip := target.effectiveIP()
					if e.deadIPs.noteTLSBlackhole(ip, time.Now()) {
						e.logLimited("deadip", "Маршрут: TLS-чёрная дыра %s · карантин 45 с", ip)
					}
				}
				_ = remote.Close()
				e.stats.groupFail(g.ID)
				e.stats.cascadeFail()
				e.demoteGroup(g.ID)
				e.logLimited("gdetect", "Маршрут: группа #%d отклонена (%s) · %s:%d", g.ID, detectLabel(detect), hostOrIP(host, target), target.Port)
				if isYouTubeEcosystem(host) && e.hasCascade(target.effectiveIP(), target.Port, initial, host, g.ID) == false {
					e.triggerYouTubeRescue()
				}
				failure = detect
				continue
			}
		}
		if failure != 0 {
			e.logLimited("gwin", "Маршрут: соединение через группу #%d · %s:%d", g.ID, hostOrIP(host, target), target.Port)
		}
		if e.deadIPs != nil {
			e.deadIPs.markOK(target.effectiveIP(), time.Now())
		}
		e.clearDeadCDN(host)
		e.clearDeadCDNIP(target.effectiveIP())
		e.clearMediaDegraded(target.effectiveIP())
		if isAISmartDNSDomain(host) {
			e.markAIProxyHealthy(target.effectiveIP())
		}
		e.recordFlow(host, target, "tcp", "dpi", g.ID)
		e.recordGroupWin(g.ID)
		e.recordGGCHost(host)
		e.hostCachePut(host, g.ID)
		e.relay(client, remote, prefix, g)
		return
	}
}

func hostOrIP(host string, target targetAddr) string {
	if host != "" {
		return host
	}
	return target.dialHost()
}

func detectLabel(detect int) string {
	switch detect {
	case DetectTLS:
		return "TLS-отклонение"
	case DetectHTTP:
		return "HTTP-ограничение"
	case DetectTO:
		return "таймаут"
	case DetectConn:
		return "соединение"
	default:
		return "сбой"
	}
}
