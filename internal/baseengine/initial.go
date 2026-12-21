package baseengine

import (
	"bytes"
	"errors"
	"net"
	"time"
)

func tlsHelloNeed(b []byte) int {
	n := len(b)
	if n == 0 {
		return 0
	}
	if b[0] != 0x16 {
		return 0
	}
	if n < 2 {
		return 5
	}
	if b[1] != 0x03 {
		return 0
	}
	if n < 5 {
		return 5
	}
	off := 0
	payload := 0
	needHS := 0
	for step := 0; step < 16; step++ {
		if off == n {
			return off + 5
		}
		if off+5 > n {
			return off + 5
		}
		if b[off] != 0x16 || b[off+1] != 0x03 {
			return 0
		}
		recLen := int(tlsU16(b, off+3))
		if recLen <= 0 || recLen > 18432 {
			return 0
		}
		if off == 0 {
			if n < 9 {
				return 9
			}
			if b[5] != 0x01 {
				return 0
			}
			hsLen := int(b[6])<<16 | int(b[7])<<8 | int(b[8])
			needHS = 4 + hsLen
			if needHS < 4 || needHS > 65536 {
				return 0
			}
		}
		recEnd := off + 5 + recLen
		if n < recEnd {
			return recEnd
		}
		payload += recLen
		if payload >= needHS {
			return recEnd
		}
		off = recEnd
		if off >= n {
			return off + 5
		}
	}
	return 0
}

func normalizeTLSHandshakeRecords(buf []byte) []byte {
	if len(buf) < 5 || buf[0] != 0x16 || buf[1] != 0x03 {
		return buf
	}
	off := 0
	records := 0
	var payload []byte
	for off+5 <= len(buf) && buf[off] == 0x16 && buf[off+1] == 0x03 {
		l := int(tlsU16(buf, off+3))
		if l <= 0 || off+5+l > len(buf) {
			return buf
		}
		payload = append(payload, buf[off+5:off+5+l]...)
		off += 5 + l
		records++
	}
	if records <= 1 {
		return buf
	}
	if off < len(buf) {
		payload = append(payload, buf[off:]...)
	}
	if len(payload) > 65535 {
		return buf
	}
	out := make([]byte, 5+len(payload))
	copy(out[:5], buf[:5])
	putU16(out, 3, uint16(len(payload)))
	copy(out[5:], payload)
	return out
}

func readInitial(conn net.Conn, max int) ([]byte, bool, error) {
	if max < 16384 {
		max = 16384
	}
	buf := make([]byte, max)
	_ = conn.SetReadDeadline(time.Now().Add(900 * time.Millisecond))
	n, err := conn.Read(buf)
	if n == 0 {
		_ = conn.SetReadDeadline(time.Time{})
		if err != nil {
			var ne net.Error
			if errors.As(err, &ne) && ne.Timeout() {
				return nil, false, nil
			}
			return nil, false, err
		}
		return nil, false, nil
	}
	tlsMode := buf[0] == 0x16
	httpMode := !tlsMode && isHTTPRequest(buf[:n])
	for n < max && (tlsMode || httpMode) {
		need := 0
		if tlsMode {
			need = tlsHelloNeed(buf[:n])
			if need <= n {
				break
			}
		} else if httpMode {
			if bytes.Contains(buf[:n], []byte("\r\n\r\n")) || bytes.Contains(buf[:n], []byte("\n\n")) || n >= 8192 {
				break
			}
			if !isHTTPRequest(buf[:n]) {
				break
			}
			need = n + 1
		}
		if need <= n {
			break
		}
		_ = conn.SetReadDeadline(time.Now().Add(250 * time.Millisecond))
		m, rerr := conn.Read(buf[n:])
		if m > 0 {
			n += m
		}
		if rerr != nil {
			break
		}
		if m == 0 {
			break
		}
	}
	_ = conn.SetReadDeadline(time.Time{})
	if tlsMode {
		return normalizeTLSHandshakeRecords(buf[:n]), true, nil
	}
	return buf[:n], true, nil
}
