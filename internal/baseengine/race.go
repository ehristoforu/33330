package baseengine

import (
	"context"
	"net"
	"net/netip"
	"sync/atomic"
	"time"
)

const (
	raceGroupDelay = 280 * time.Millisecond
	raceMaxGroups  = 3
)

func canRaceGroup(g *Group) bool {
	if g == nil || g.Detect != 0 || g.HostFakeSplit || g.RST || g.DropQuic {
		return false
	}
	for _, p := range g.Parts {
		if p.Mode == PartFake || p.Mode == PartOOB || p.Mode == PartDisOOB {
			return false
		}
	}
	for _, p := range g.TLSRec {
		if p.Mode == PartFake || p.Mode == PartOOB || p.Mode == PartDisOOB {
			return false
		}
	}
	return true
}

func (e *Engine) raceCandidates(dst netip.Addr, port int, buf []byte, host string) []*Group {
	if !e.cfg.RaceGroups {
		return nil
	}
	out := make([]*Group, 0, raceMaxGroups)
	for _, g := range e.cfg.Groups {
		if g.Detect != 0 || !canRaceGroup(g) || !e.matchTCPFilters(g, dst, port, buf, host) {
			continue
		}
		out = append(out, g)
		if len(out) >= raceMaxGroups {
			break
		}
	}
	return out
}

type raceOutcome struct {
	g      *Group
	remote *net.TCPConn
	prefix []byte
	ok     bool
}

func (e *Engine) raceConnect(client net.Conn, target targetAddr, initial []byte, host string) bool {
	if !e.cfg.RaceGroups || (!isTLSClientHello(initial) && !isHTTPRequest(initial)) {
		return false
	}
	dst := target.effectiveIP()
	groups := e.raceCandidates(dst, target.Port, initial, host)
	if len(groups) < 2 {
		return false
	}
	ctx, cancel := context.WithTimeout(e.ctx, 8*time.Second)
	defer cancel()
	ready := make(chan raceOutcome, len(groups))
	for i, g := range groups {
		go func(idx int, group *Group) {
			if idx > 0 {
				timer := time.NewTimer(time.Duration(idx) * raceGroupDelay)
				select {
				case <-timer.C:
				case <-ctx.Done():
					timer.Stop()
					ready <- raceOutcome{}
					return
				}
			}
			e.stats.groupCall(group.ID)
			remote, err := e.dialTCP(ctx, group, target)
			if err != nil {
				e.stats.groupFail(group.ID)
				ready <- raceOutcome{}
				return
			}
			var taken atomic.Bool
			finished := make(chan struct{})
			go func() {
				select {
				case <-ctx.Done():
					if !taken.Load() {
						_ = remote.Close()
					}
				case <-finished:
				}
			}()
			var info ProtoInfo
			if err := e.sendInitial(remote, initial, group, &info, dst); err != nil {
				close(finished)
				_ = remote.Close()
				e.stats.groupFail(group.ID)
				ready <- raceOutcome{}
				return
			}
			prefix, detect, _ := e.readServerPrefix(remote, initial, group)
			if detect != 0 {
				close(finished)
				_ = remote.Close()
				e.stats.groupFail(group.ID)
				ready <- raceOutcome{}
				return
			}
			taken.Store(true)
			close(finished)
			ready <- raceOutcome{g: group, remote: remote, prefix: prefix, ok: true}
		}(i, g)
	}
	var winner *raceOutcome
	consumed := 0
	for consumed < len(groups) {
		res := <-ready
		consumed++
		if res.ok {
			copyRes := res
			winner = &copyRes
			cancel()
			break
		}
	}
	if winner == nil {
		return false
	}
	go func(received int) {
		for i := received; i < len(groups); i++ {
			res := <-ready
			if res.remote != nil {
				_ = res.remote.Close()
			}
		}
	}(consumed)
	if e.deadIPs != nil {
		e.deadIPs.markOK(dst, time.Now())
	}
	e.clearDeadCDN(host)
	e.clearDeadCDNIP(dst)
	e.clearMediaDegraded(dst)
	e.recordFlow(host, target, "tcp", "race", winner.g.ID)
	e.recordGroupWin(winner.g.ID)
	e.recordGGCHost(host)
	e.hostCachePut(host, winner.g.ID)
	e.relay(client, winner.remote, winner.prefix, winner.g)
	return true
}
