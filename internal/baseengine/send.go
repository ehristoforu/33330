package baseengine

import (
	"net"
	"net/netip"
	"sort"
	"time"
)

const (
	tlsChunkGap  = 3 * time.Millisecond
	tlsChunkSize = 240
	tlsBigHello  = 900
)

type wireAction struct {
	pos  int
	mode int
}

func actionPriority(mode int) int {
	switch mode {
	case PartFake:
		return 5
	case PartDisOOB:
		return 4
	case PartOOB:
		return 3
	case PartDisorder:
		return 2
	default:
		return 1
	}
}

func (e *Engine) sendInitial(c *net.TCPConn, original []byte, g *Group, info *ProtoInfo, dst netip.Addr) error {
	buf := applyTransforms(original, g, info)
	if len(buf) == 0 {
		return nil
	}
	if g.HostFakeSplit && isTLSClientHello(buf) {
		if handled, err := e.sendHostFakeSplit(c, buf, info, g, dst); handled {
			if g.DropSack && !g.WSSize {
				detachDropSack(c)
			}
			return err
		}
	}
	if g.HRR && isTLSClientHello(buf) {
		if handled, err := sendHRRDesync(c, buf); handled {
			if g.DropSack && !g.WSSize {
				detachDropSack(c)
			}
			return err
		}
	}
	actions := buildWireActions(buf, g, info)
	if err := e.sendWireActions(c, buf, info, g, dst, actions); err != nil {
		return err
	}
	if g.DropSack && !g.WSSize {
		detachDropSack(c)
	}
	return nil
}

func buildWireActions(buf []byte, g *Group, info *ProtoInfo) []wireAction {
	actions := make([]wireAction, 0, len(g.Parts)+8)
	cursor := 0
	lastFake := -1
	for _, p := range g.Parts {
		count := 1
		if p.Repeat > 1 {
			count = p.Repeat
		}
		for occ := 0; occ < count; occ++ {
			pos64 := genOffset(p, buf, len(buf), cursor, info) + int64(p.Stride*occ)
			if pos64 < 0 || pos64 > int64(len(buf)) {
				continue
			}
			pos := int(pos64)
			mode := p.Mode
			switch mode {
			case PartDisorder:
				if occ%2 == 1 {
					mode = PartSplit
				}
			case PartDisOOB:
				if occ%2 == 1 {
					mode = PartOOB
				}
			case PartFake:
				if p.Pos < 0 && p.Flag&OffsetEnd != 0 && len(buf) > 8 {
					pos = len(buf) - 4
				}
			}
			if mode == PartFake && pos >= len(buf) && len(buf) > 4 {
				pos = len(buf) - 4
			}
			if pos <= 0 || pos >= len(buf) {
				continue
			}
			actions = append(actions, wireAction{pos: pos, mode: mode})
			if mode == PartFake && pos > lastFake {
				lastFake = pos
			}
		}
	}
	actions = appendTLSBoundaryActions(actions, buf, lastFake)
	sort.SliceStable(actions, func(i, j int) bool { return actions[i].pos < actions[j].pos })
	dedup := actions[:0]
	for _, a := range actions {
		if n := len(dedup); n > 0 && dedup[n-1].pos == a.pos {
			if actionPriority(a.mode) > actionPriority(dedup[n-1].mode) {
				dedup[n-1] = a
			}
			continue
		}
		dedup = append(dedup, a)
	}
	return dedup
}

func appendTLSBoundaryActions(actions []wireAction, buf []byte, lastFake int) []wireAction {
	if !isTLSClientHello(buf) || len(buf) < 64 {
		return actions
	}
	hasFake := false
	for _, a := range actions {
		if a.mode == PartFake {
			hasFake = true
			break
		}
	}
	occupied := make(map[int]bool, len(actions)+8)
	for _, a := range actions {
		occupied[a.pos] = true
	}
	for off := 0; off+5 <= len(buf); {
		if buf[off] != 0x16 || buf[off+1] != 0x03 {
			break
		}
		rl := int(tlsU16(buf, off+3))
		if rl <= 0 || off+5+rl > len(buf) {
			break
		}
		next := off + 5 + rl
		if next < len(buf) && next > lastFake && !occupied[next] {
			actions = append(actions, wireAction{pos: next, mode: PartSplit})
			occupied[next] = true
		}
		off = next
	}
	if len(buf) <= tlsBigHello || hasFake {
		return actions
	}
	points := []int{0, len(buf)}
	for _, a := range actions {
		if a.pos > 0 && a.pos < len(buf) {
			points = append(points, a.pos)
		}
	}
	sort.Ints(points)
	for i := 0; i+1 < len(points); i++ {
		start, end := points[i], points[i+1]
		for p := start + tlsChunkSize; p < end; p += tlsChunkSize {
			if !occupied[p] {
				actions = append(actions, wireAction{pos: p, mode: PartSplit})
				occupied[p] = true
			}
		}
	}
	return actions
}
