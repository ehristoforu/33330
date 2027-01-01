package obfs

import (
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha1"
	"encoding/binary"
)

func (s *Session) wrapSRTP(payload []byte) ([]byte, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.count
	s.count++
	seq := s.init + uint16(c)
	ts := s.ts0 + uint32(c)*960 + uint32(c>>16)
	padMax := 24
	if s.cfg.Video {
		padMax = 60
	}
	padTotal := randomInt(padMax-1) + 1
	hdr := ExtHeaderLen
	out := make([]byte, hdr+len(payload)+MACLen+padTotal)
	out[0] = 0x80 | 0x20 | 0x10
	out[1] = s.cfg.PT & 0x7f
	binary.BigEndian.PutUint16(out[2:4], seq)
	binary.BigEndian.PutUint32(out[4:8], ts)
	binary.BigEndian.PutUint32(out[8:12], s.cfg.SSRC)
	binary.BigEndian.PutUint16(out[12:14], 0xBEDE)
	binary.BigEndian.PutUint16(out[14:16], 2)
	out[16] = 0x32
	out[20] = 0x51
	binary.BigEndian.PutUint16(out[21:23], seq)
	body := out[hdr : hdr+len(payload)+MACLen]
	iv := srtpIV(s.cfg.SSRC, seq, ts)
	cipher.NewCTR(s.block, iv).XORKeyStream(body[:len(payload)], payload)
	m := hmac.New(sha1.New, s.mac)
	m.Write(out[:hdr+len(payload)])
	copy(body[len(payload):], m.Sum(nil)[:MACLen])
	if _, err := rand.Read(out[hdr+len(payload)+MACLen : len(out)-1]); err != nil {
		return nil, err
	}
	out[len(out)-1] = byte(padTotal)
	return out, nil
}

func (s *Session) unwrapSRTP(pkt []byte) ([]byte, error) {
	if len(pkt) < ExtHeaderLen+MACLen {
		return nil, ErrShort
	}
	if pkt[0]>>6 != 2 {
		return nil, ErrAuth
	}
	ssrc := binary.BigEndian.Uint32(pkt[8:12])
	seq := binary.BigEndian.Uint16(pkt[2:4])
	ts := binary.BigEndian.Uint32(pkt[4:8])
	for _, tail := range []int{padLen(pkt), padLen(pkt) + 1} {
		end := len(pkt) - tail
		if end < ExtHeaderLen+MACLen {
			continue
		}
		bodyEnd := end - MACLen
		m := hmac.New(sha1.New, s.mac)
		m.Write(pkt[:bodyEnd])
		if !hmac.Equal(pkt[bodyEnd:end], m.Sum(nil)[:MACLen]) {
			continue
		}
		if !s.replay.Accept(s.cfg.Key, pkt) {
			return nil, ErrAuth
		}
		out := make([]byte, bodyEnd-ExtHeaderLen)
		iv := srtpIV(ssrc, seq, ts)
		cipher.NewCTR(s.block, iv).XORKeyStream(out, pkt[ExtHeaderLen:bodyEnd])
		return out, nil
	}
	return nil, ErrAuth
}

func srtpIV(ssrc uint32, seq uint16, ts uint32) []byte {
	iv := make([]byte, 16)
	binary.BigEndian.PutUint32(iv[0:4], ssrc)
	binary.BigEndian.PutUint32(iv[4:8], uint32(seq)<<16)
	binary.BigEndian.PutUint32(iv[8:12], ts)
	return iv
}

func randomInt(max int) int {
	if max <= 0 {
		return 0
	}
	var b [1]byte
	if _, err := rand.Read(b[:]); err != nil {
		return 0
	}
	return int(b[0]) % (max + 1)
}
