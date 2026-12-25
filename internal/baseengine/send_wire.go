package baseengine

import (
	"net"
	"net/netip"
	"time"
)

func (e *Engine) sendWireActions(c *net.TCPConn, buf []byte, info *ProtoInfo, g *Group, dst netip.Addr, actions []wireAction) error {
	cursor := 0
	dropped := false
	segsAfterDrop := 0
	for _, a := range actions {
		if a.pos <= cursor || a.pos >= len(buf) {
			continue
		}
		chunk := buf[cursor:a.pos]
		switch a.mode {
		case PartDisorder:
			ttl := g.DisorderTTL
			if ttl <= 0 {
				ttl = 1
			}
			_ = setSocketTTL(c, ttl)
			err := writeRaw(c, chunk)
			_ = setSocketTTL(c, e.cfg.DefTTL)
			if err != nil {
				return err
			}
			dropped = true
			segsAfterDrop = 0
		case PartDisOOB:
			ttl := g.DisorderTTL
			if ttl <= 0 {
				ttl = 1
			}
			_ = setSocketTTL(c, ttl)
			_, err := sendOOB(c, buf, cursor, a.pos, g.OOBChar)
			_ = setSocketTTL(c, e.cfg.DefTTL)
			if err != nil {
				if err := writeRaw(c, chunk); err != nil {
					return err
				}
			}
			dropped = true
			segsAfterDrop = 0
		case PartOOB:
			if _, err := sendOOB(c, buf, cursor, a.pos, g.OOBChar); err != nil {
				if err := writeRaw(c, chunk); err != nil {
					return err
				}
			}
			if dropped {
				segsAfterDrop++
			}
		case PartFake:
			fake := buildFake(g, buf, info, cursor, len(chunk))
			ttl := e.fakeTTL(g, dst, false)
			if ttl <= 0 {
				ttl = g.TTL
			}
			if err := sendFakeChunk(c, fake, chunk, len(chunk), ttl, e.cfg.DefTTL); err != nil {
				if err := writeRaw(c, chunk); err != nil {
					return err
				}
			}
			dropped = true
			segsAfterDrop = 0
		default:
			if err := writeRaw(c, chunk); err != nil {
				return err
			}
			if dropped {
				segsAfterDrop++
			}
		}
		cursor = a.pos
		if cursor < len(buf) {
			time.Sleep(tlsChunkGap)
		}
	}
	if cursor >= len(buf) {
		return nil
	}
	tail := buf[cursor:]
	if dropped && segsAfterDrop < 4 {
		return writeFastRetransmitTail(c, tail, tlsChunkSize, 4-segsAfterDrop, tlsChunkGap)
	}
	if isTLSClientHello(buf) && len(tail) > 280 {
		return writeChunkedGap(c, tail, 280, tlsChunkGap)
	}
	return writeRaw(c, tail)
}

func writeFastRetransmitTail(c *net.TCPConn, data []byte, maxChunk, minSegments int, gap time.Duration) error {
	if len(data) == 0 {
		return nil
	}
	if minSegments < 1 {
		minSegments = 1
	}
	if maxChunk <= 0 {
		maxChunk = tlsChunkSize
	}
	chunkSize := maxChunk
	if minSegments > 1 && len(data) >= minSegments {
		chunkSize = len(data) / minSegments
		if chunkSize < 1 {
			chunkSize = 1
		}
		if chunkSize > maxChunk {
			chunkSize = maxChunk
		}
	}
	for off := 0; off < len(data); off += chunkSize {
		end := off + chunkSize
		if end > len(data) {
			end = len(data)
		}
		if off > 0 && gap > 0 {
			time.Sleep(gap)
		}
		if err := writeRaw(c, data[off:end]); err != nil {
			return err
		}
	}
	return nil
}

func writeChunkedGap(c *net.TCPConn, data []byte, chunk int, gap time.Duration) error {
	if len(data) == 0 {
		return nil
	}
	if chunk <= 0 {
		return writeRaw(c, data)
	}
	for off := 0; off < len(data); off += chunk {
		end := off + chunk
		if end > len(data) {
			end = len(data)
		}
		if off > 0 && gap > 0 {
			time.Sleep(gap)
		}
		if err := writeRaw(c, data[off:end]); err != nil {
			return err
		}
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
	time.Sleep(tlsChunkGap)
	left := buf[spanStart:mid]
	right := buf[mid:spanEnd]
	suffix := buf[spanEnd:]
	useFake := g.AutoTTLDelta > 0 || g.TTLSet
	tailChunk := tlsChunkSize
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
		time.Sleep(tlsChunkGap)
		if err := writeChunkedGap(c, suffix, tailChunk, 2*time.Millisecond); err != nil {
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
	time.Sleep(tlsChunkGap)
	if err := writeChunkedGap(c, suffix, tailChunk, 2*time.Millisecond); err != nil {
		return true, err
	}
	return true, nil
}

func writeChunked(c *net.TCPConn, data []byte, chunk int) error {
	return writeChunkedGap(c, data, chunk, 2*time.Millisecond)
}
