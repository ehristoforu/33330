package baseengine

import (
	"net"
	"sort"
	"time"
)

func tlsHelloOffset(buf []byte) int {
	if len(buf) >= 43 && buf[0] == 0x16 && buf[1] == 0x03 && buf[5] == 0x01 {
		return 0
	}
	if len(buf) >= 49 && buf[0] == 0x14 && buf[1] == 0x03 && buf[2] == 0x03 &&
		buf[3] == 0x00 && buf[4] == 0x01 && buf[5] == 0x01 {
		if buf[6] == 0x16 && buf[7] == 0x03 && buf[11] == 0x01 {
			return 6
		}
	}
	return -1
}

func buildHRRDesyncPlan(buf []byte) (prefix []byte, framed []byte, offsets []int, ok bool) {
	off := tlsHelloOffset(buf)
	if off < 0 || off+5 > len(buf) {
		return nil, nil, nil, false
	}
	ch := buf[off:]
	recLen := int(tlsU16(ch, 3))
	if recLen <= 0 || 5+recLen > len(ch) {
		return nil, nil, nil, false
	}
	var info ProtoInfo
	analyze(ch, &info)
	if info.HostPos <= 0 || info.HostLen < 4 || info.SLDLen < 2 || info.HostPos+info.HostLen > 5+recLen {
		return nil, nil, nil, false
	}
	sniStart := info.HostPos
	sniEnd := info.HostPos + info.HostLen
	midSLD := info.SLDPos + info.SLDLen/2
	cuts := []int{sniStart + 1 - 5, midSLD - 5, sniEnd - 6}
	clean := make([]int, 0, 3)
	for _, c := range cuts {
		if c <= 0 || c >= recLen {
			continue
		}
		if len(clean) > 0 && c <= clean[len(clean)-1] {
			continue
		}
		clean = append(clean, c)
	}
	if len(clean) == 0 {
		return nil, nil, nil, false
	}
	body := ch[5 : 5+recLen]
	parts := make([][]byte, 0, len(clean)+1)
	prev := 0
	for _, c := range clean {
		if c > prev {
			parts = append(parts, body[prev:c])
			prev = c
		}
	}
	if prev < len(body) {
		parts = append(parts, body[prev:])
	}
	if len(parts) < 2 {
		return nil, nil, nil, false
	}
	framed = make([]byte, 0, recLen+5*len(parts))
	for _, part := range parts {
		framed = append(framed, ch[0], ch[1], ch[2])
		framed = append(framed, byte(len(part)>>8), byte(len(part)))
		framed = append(framed, part...)
	}
	if off > 0 {
		prefix = append([]byte(nil), buf[:off]...)
	}
	raw := make([]int, 0, 1+len(clean))
	raw = append(raw, sniStart)
	for i, c := range clean {
		raw = append(raw, c+(i+1)*5)
	}
	sort.Ints(raw)
	for _, pos := range raw {
		if pos <= 0 || pos >= len(framed) {
			continue
		}
		if len(offsets) > 0 && pos <= offsets[len(offsets)-1] {
			continue
		}
		offsets = append(offsets, pos)
	}
	if len(offsets) == 0 {
		return prefix, framed, nil, true
	}
	return prefix, framed, offsets, true
}

func sendHRRDesync(c *net.TCPConn, buf []byte) (bool, error) {
	prefix, framed, offsets, ok := buildHRRDesyncPlan(buf)
	if !ok {
		return false, nil
	}
	if len(prefix) > 0 {
		if err := writeRaw(c, prefix); err != nil {
			return true, err
		}
		time.Sleep(2 * time.Millisecond)
	}
	prev := 0
	for _, splitAt := range offsets {
		if splitAt > prev && splitAt < len(framed) {
			if err := writeRaw(c, framed[prev:splitAt]); err != nil {
				return true, err
			}
			time.Sleep(3 * time.Millisecond)
			prev = splitAt
		}
	}
	if prev < len(framed) {
		if err := writeRaw(c, framed[prev:]); err != nil {
			return true, err
		}
	}
	return true, nil
}
