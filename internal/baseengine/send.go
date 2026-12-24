package baseengine

import (
	"net"
	"net/netip"
	"time"
)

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
	cursor := 0
	partsDone := false
	for _, p := range g.Parts {
		if partsDone {
			break
		}
		count := 1
		if p.Repeat > 1 && p.Stride != 0 {
			count = p.Repeat
		}
		for occ := 0; occ < count; occ++ {
			pos64 := genOffset(p, buf, len(buf), cursor, info) + int64(p.Stride*occ)
			if pos64 < 0 || pos64 < int64(cursor) {
				partsDone = true
				break
			}
			pos := int(pos64)
			if pos > len(buf) {
				pos = len(buf)
			}
			if pos == cursor && p.Mode != PartFake && p.Mode != PartOOB && p.Mode != PartDisOOB {
				continue
			}
			chunkLen := pos - cursor
			switch p.Mode {
			case PartDisorder:
				if occ%2 == 0 {
					_ = setSocketTTL(c, g.DisorderTTL)
				}
				if err := writeRaw(c, buf[cursor:pos]); err != nil {
					_ = setSocketTTL(c, e.cfg.DefTTL)
					return err
				}
				_ = setSocketTTL(c, e.cfg.DefTTL)
				if chunkLen > 0 && pos < len(buf) {
					time.Sleep(500 * time.Microsecond)
				}
				cursor = pos
			case PartDisOOB:
				if occ%2 == 0 {
					_ = setSocketTTL(c, g.DisorderTTL)
				}
				sent, err := sendOOB(c, buf, cursor, pos, g.OOBChar)
				_ = setSocketTTL(c, e.cfg.DefTTL)
				if err != nil {
					if werr := writeRaw(c, buf[cursor:pos]); werr != nil {
						return werr
					}
					cursor = pos
				} else {
					cursor += sent
				}
			case PartSplit, PartNone:
				if err := writeRaw(c, buf[cursor:pos]); err != nil {
					return err
				}
				if chunkLen > 0 && pos < len(buf) {
					time.Sleep(500 * time.Microsecond)
				}
				cursor = pos
			case PartOOB:
				sent, err := sendOOB(c, buf, cursor, pos, g.OOBChar)
				if err != nil {
					if err := writeRaw(c, buf[cursor:pos]); err != nil {
						return err
					}
					cursor = pos
				} else {
					cursor += sent
				}
			case PartFake:
				if chunkLen > 0 {
					fake := buildFake(g, buf, info, cursor, chunkLen)
					ttl := e.fakeTTL(g, dst, false)
					if ttl <= 0 {
						ttl = g.TTL
					}
					if err := sendFakeChunk(c, fake, buf[cursor:pos], chunkLen, ttl, e.cfg.DefTTL); err != nil {
						if err := writeRaw(c, buf[cursor:pos]); err != nil {
							return err
						}
					}
					cursor = pos
				}
			}
		}
	}
	if cursor < len(buf) {
		if err := writeRaw(c, buf[cursor:]); err != nil {
			return err
		}
	}
	if g.DropSack && !g.WSSize {
		detachDropSack(c)
	}
	return nil
}

func (e *Engine) sendHostFakeSplit(c *net.TCPConn, buf []byte, info *ProtoInfo, g *Group, dst netip.Addr) (bool, error) {
	spanStart := info.HostPos
	spanEnd := info.HostPos + info.HostLen
	if spanStart <= 0 || info.HostLen < 2 || spanEnd > len(buf) {
		return false, nil
	}
	var mid int
	switch g.HFSAnchor {
	case 1:
		mid = spanStart + info.HostLen/2
	case 2:
		mid = spanStart + 1
	default:
		if info.SLDLen > 1 {
			mid = info.SLDPos + info.SLDLen/2
		} else {
			mid = spanStart + info.HostLen/2
		}
	}
	if mid <= spanStart {
		mid = spanStart + 1
	}
	if mid >= spanEnd {
		mid = spanEnd - 1
	}
	decoy := g.HFSSNI
	if decoy == "" {
		decoy = pickFakeSNI(g)
	}
	if decoy == "" {
		decoy = "www.google.com"
	}
	fakeBytes := synthesizeSameLengthHost(info.HostLen, decoy)
	prefix := buf[:spanStart]
	if err := writeRaw(c, prefix); err != nil {
		return true, err
	}
	time.Sleep(3 * time.Millisecond)
	left := buf[spanStart:mid]
	right := buf[mid:spanEnd]
	suffix := buf[spanEnd:]
	useFake := g.AutoTTLDelta > 0 || g.TTLSet
	tailChunk := 240
	if g.MSS > 0 {
		tailChunk = clampInt(g.MSS, 88, 480)
	}
	if useFake && !(g.HFSNoFake1 && g.HFSNoFake2) {
		realSNI := make([]byte, 0, len(left)+len(right))
		realSNI = append(realSNI, left...)
		realSNI = append(realSNI, right...)
		ttl := e.fakeTTL(g, dst, false)
		if ttl <= 0 {
			ttl = g.TTL
		}
		if g.HFSNoFake1 && len(right) > 0 {
			if g.HFSDisorder {
				_ = setSocketTTL(c, g.DisorderTTL)
			}
			if err := writeRaw(c, left); err != nil {
				_ = setSocketTTL(c, e.cfg.DefTTL)
				return true, err
			}
			_ = setSocketTTL(c, e.cfg.DefTTL)
			time.Sleep(2 * time.Millisecond)
			fakePart := fakeBytes[:len(right)]
			_ = sendFakeChunk(c, fakePart, right, len(right), ttl, e.cfg.DefTTL)
		} else {
			_ = sendFakeChunk(c, fakeBytes, realSNI, len(realSNI), ttl, e.cfg.DefTTL)
		}
		time.Sleep(3 * time.Millisecond)
		if err := writeChunked(c, suffix, tailChunk); err != nil {
			return true, err
		}
		return true, nil
	}
	if g.HFSDisorder {
		_ = setSocketTTL(c, g.DisorderTTL)
	}
	if err := writeRaw(c, left); err != nil {
		_ = setSocketTTL(c, e.cfg.DefTTL)
		return true, err
	}
	_ = setSocketTTL(c, e.cfg.DefTTL)
	time.Sleep(2 * time.Millisecond)
	if g.HFSChunks == 3 && len(right) >= 2 {
		cut := len(right) / 2
		if err := writeRaw(c, right[:cut]); err != nil {
			return true, err
		}
		time.Sleep(2 * time.Millisecond)
		if err := writeRaw(c, right[cut:]); err != nil {
			return true, err
		}
	} else if err := writeRaw(c, right); err != nil {
		return true, err
	}
	time.Sleep(3 * time.Millisecond)
	if err := writeChunked(c, suffix, tailChunk); err != nil {
		return true, err
	}
	return true, nil
}

func writeChunked(c *net.TCPConn, data []byte, chunk int) error {
	if len(data) == 0 {
		return nil
	}
	if chunk <= 0 {
		return writeRaw(c, data)
	}
	for len(data) > 0 {
		n := chunk
		if n > len(data) {
			n = len(data)
		}
		if err := writeRaw(c, data[:n]); err != nil {
			return err
		}
		data = data[n:]
		if len(data) > 0 {
			time.Sleep(2 * time.Millisecond)
		}
	}
	return nil
}
