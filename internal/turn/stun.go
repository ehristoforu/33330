package turn

import (
	"crypto/hmac"
	"crypto/md5"
	"crypto/rand"
	"crypto/sha1"
	"encoding/binary"
	"errors"
	"hash/crc32"
	"net"
)

const (
	magicCookie = 0x2112A442

	typeBindingRequest   = 0x0001
	typeBindingSuccess   = 0x0101
	typeBindingError     = 0x0111
	typeAllocateRequest  = 0x0003
	typeAllocateSuccess  = 0x0103
	typeAllocateError    = 0x0113
	typeRefreshRequest   = 0x0004
	typeRefreshSuccess   = 0x0104
	typeRefreshError     = 0x0114
	typePermissionReq    = 0x0008
	typePermissionSucc   = 0x0108
	typePermissionErr    = 0x0118
	typeChannelBindReq   = 0x0009
	typeChannelBindSucc  = 0x0109
	typeChannelBindErr   = 0x0119
	typeSendIndication   = 0x0016
	typeDataIndication   = 0x0017

	attrMapped        = 0x0001
	attrUsername      = 0x0006
	attrIntegrity     = 0x0008
	attrErrorCode     = 0x0009
	attrChannelNumber = 0x000C
	attrLifetime      = 0x000D
	attrXorPeer       = 0x0012
	attrData          = 0x0013
	attrRealm         = 0x0014
	attrNonce         = 0x0015
	attrXorRelayed    = 0x0016
	attrRequested     = 0x0019
	attrXorMapped     = 0x0020
	attrFingerprint   = 0x8028
	attrSoftware      = 0x8022
)

var (
	errSTUN       = errors.New("turn: malformed STUN message")
	errSTUNAuth   = errors.New("turn: STUN authentication failed")
	errSTUNCode   = errors.New("turn: STUN error")
)

type stunAttr struct {
	Type  uint16
	Value []byte
}

type stunMsg struct {
	Type   uint16
	TxID   [12]byte
	Attrs  []stunAttr
	Raw    []byte
	Method uint16
	Class  uint8
}

func newSTUN(typ uint16) *stunMsg {
	m := &stunMsg{Type: typ}
	_, _ = rand.Read(m.TxID[:])
	m.Method = typ & 0x0FEF
	m.Class = uint8((typ >> 4) & 1)
	return m
}

func (m *stunMsg) add(t uint16, v []byte) {
	m.Attrs = append(m.Attrs, stunAttr{Type: t, Value: append([]byte(nil), v...)})
}

func (m *stunMsg) addU32(t uint16, v uint32) {
	var b [4]byte
	binary.BigEndian.PutUint32(b[:], v)
	m.add(t, b[:])
}

func (m *stunMsg) addXorAddr(t uint16, ip []byte, port int) {
	ip4 := net.IP(ip).To4()
	if ip4 == nil {
		ip4 = make([]byte, 4)
	}
	v := make([]byte, 8)
	v[0] = 0x00
	v[1] = 0x01 // IPv4 family
	binary.BigEndian.PutUint16(v[2:4], uint16(port)^uint16(magicCookie>>16))
	var cookie [4]byte
	binary.BigEndian.PutUint32(cookie[:], magicCookie)
	for i := 0; i < 4; i++ {
		v[4+i] = ip4[i] ^ cookie[i]
	}
	m.add(t, v)
}

func (m *stunMsg) get(t uint16) ([]byte, bool) {
	for _, a := range m.Attrs {
		if a.Type == t {
			return a.Value, true
		}
	}
	return nil, false
}

func (m *stunMsg) marshal(key []byte) []byte {
	var body []byte
	for _, a := range m.Attrs {
		body = appendAttr(body, a.Type, a.Value)
	}
	// Message integrity is added last (before fingerprint).
	if key != nil {
		body = appendAttr(body, attrIntegrity, make([]byte, 20))
	}
	if key != nil {
		// Length must include the integrity attribute.
		hdr := makeHeader(m.Type, len(body), m.TxID)
		mac := hmac.New(sha1.New, key)
		mac.Write(hdr)
		mac.Write(body[:len(body)-20])
		copy(body[len(body)-20:], mac.Sum(nil))
	}
	// Fingerprint is optional; include it when integrity is present.
	body = appendAttr(body, attrFingerprint, make([]byte, 4))
	hdr := makeHeader(m.Type, len(body), m.TxID)
	crc := crc32.ChecksumIEEE(append(hdr, body[:len(body)-8]...)) ^ 0x5354554e
	binary.BigEndian.PutUint32(body[len(body)-4:], crc)
	return append(hdr, body...)
}

func makeHeader(typ uint16, length int, txid [12]byte) []byte {
	h := make([]byte, 20)
	binary.BigEndian.PutUint16(h[0:2], typ)
	binary.BigEndian.PutUint16(h[2:4], uint16(length))
	binary.BigEndian.PutUint32(h[4:8], magicCookie)
	copy(h[8:20], txid[:])
	return h
}

func appendAttr(b []byte, t uint16, v []byte) []byte {
	b = append(b, byte(t>>8), byte(t))
	b = append(b, byte(len(v)>>8), byte(len(v)))
	b = append(b, v...)
	for len(b)%4 != 0 {
		b = append(b, 0)
	}
	return b
}

func parseSTUN(b []byte) (*stunMsg, error) {
	if len(b) < 20 {
		return nil, errSTUN
	}
	typ := binary.BigEndian.Uint16(b[0:2])
	n := int(binary.BigEndian.Uint16(b[2:4]))
	if n+20 > len(b) {
		return nil, errSTUN
	}
	if binary.BigEndian.Uint32(b[4:8]) != magicCookie {
		return nil, errSTUN
	}
	m := &stunMsg{Type: typ, Raw: b[:20+n]}
	copy(m.TxID[:], b[8:20])
	m.Method = typ & 0x0FEF
	m.Class = uint8((typ >> 4) & 1)
	off := 20
	for off+4 <= 20+n {
		at := binary.BigEndian.Uint16(b[off : off+2])
		al := int(binary.BigEndian.Uint16(b[off+2 : off+4]))
		off += 4
		if off+al > 20+n {
			return nil, errSTUN
		}
		m.Attrs = append(m.Attrs, stunAttr{Type: at, Value: b[off : off+al]})
		off += al
		off = (off + 3) &^ 3
	}
	return m, nil
}

func (m *stunMsg) verify(key []byte) bool {
	v, ok := m.get(attrIntegrity)
	if !ok || len(v) != 20 {
		return false
	}
	// Rebuild without fingerprint, with the received integrity value zeroed.
	body := make([]byte, 0, len(m.Raw))
	for _, a := range m.Attrs {
		if a.Type == attrFingerprint {
			continue
		}
		body = appendAttr(body, a.Type, a.Value)
	}
	// body currently includes the real integrity; zero it.
	off := 0
	for off+4 <= len(body) {
		t := binary.BigEndian.Uint16(body[off : off+2])
		l := int(binary.BigEndian.Uint16(body[off+2 : off+4]))
		if t == attrIntegrity {
			for i := 0; i < l; i++ {
				body[off+4+i] = 0
			}
			break
		}
		off += 4 + l
		off = (off + 3) &^ 3
	}
	hdr := makeHeader(m.Type, len(body), m.TxID)
	mac := hmac.New(sha1.New, key)
	mac.Write(hdr)
	mac.Write(body[:len(body)-20])
	return hmac.Equal(mac.Sum(nil), v)
}

func errorCode(m *stunMsg) (int, string) {
	v, ok := m.get(attrErrorCode)
	if !ok || len(v) < 4 {
		return 0, ""
	}
	// STUN error code is class*100 + number (e.g. class=4, number=1 => 401),
	// not a bit field. The old shift produced 1025 and broke 401/438 handling.
	code := int(v[2]&0x07)*100 + int(v[3])
	msg := string(v[4:])
	return code, msg
}

func longTermKey(username, realm, password string) []byte {
	h := md5.Sum([]byte(username + ":" + realm + ":" + password))
	return h[:]
}
