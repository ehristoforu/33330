package obfs

import (
	"crypto/rand"
	"encoding/binary"
)

func (s *Session) Wrap(payload []byte) ([]byte, error) {
	if s.cfg.Mode == ModeSRTP {
		return s.wrapSRTP(payload)
	}
	f, err := s.state.Next(&s.cfg, len(payload))
	if err != nil {
		return nil, err
	}
	pad, err := Shape(&s.cfg, &f, len(payload))
	if err != nil {
		return nil, err
	}
	hdr := HeaderLenLegacy
	if f.Ext {
		hdr = HeaderLenFull
	}
	out := make([]byte, hdr+len(payload)+TagLen+pad)
	PutHeader(out, f, pad > 0)
	nonce := buildNonce(f.SSRC, f.Seq, f.TS)
	s.aead.Seal(out[hdr:hdr], nonce[:], payload, out[:hdr])
	if pad > 1 {
		if _, err := rand.Read(out[hdr+len(payload)+TagLen : len(out)-1]); err != nil {
			return nil, err
		}
	}
	if pad > 0 {
		out[len(out)-1] = byte(pad)
	}
	return out, nil
}

func (s *Session) Unwrap(pkt []byte) ([]byte, error) {
	if s.cfg.Mode == ModeSRTP {
		return s.unwrapSRTP(pkt)
	}
	if len(pkt) < HeaderLen+1 || pkt[0]>>6 != 2 {
		return nil, ErrShort
	}
	hdr, err := HeaderLength(pkt)
	if err != nil || len(pkt) < hdr+TagLen {
		return nil, ErrShort
	}
	seq := binary.BigEndian.Uint16(pkt[2:4])
	ts := binary.BigEndian.Uint32(pkt[4:8])
	ssrc := binary.BigEndian.Uint32(pkt[8:12])
	nonce := buildNonce(ssrc, seq, ts)

	tails := []int{0}
	if pkt[0]&0x20 != 0 {
		tails = []int{padLen(pkt), padLen(pkt) + 1}
	}
	var out []byte
	for _, tail := range tails {
		end := len(pkt) - tail
		if end < hdr+TagLen {
			continue
		}
		plain, err := s.aead.Open(nil, nonce[:], pkt[hdr:end], pkt[:hdr])
		if err == nil {
			out = plain
			break
		}
	}
	if out == nil {
		return nil, ErrAuth
	}
	if !s.replay.Accept(s.cfg.Key, pkt) {
		return nil, ErrAuth
	}
	s.notePeer(pkt)
	s.follow()
	return out, nil
}

func (s *Session) notePeer(pkt []byte) {
	ext := PeerWantsExtension(pkt)
	dual := PeerAcceptsDual(pkt) || s.replay.Paired()
	s.peerMutex.Lock()
	if ext {
		s.peerExt = true
	}
	if dual {
		s.peerDual = true
	}
	s.peerMutex.Unlock()
}

func (s *Session) ApplyPeer() (ext, dual bool) {
	peerExt, peerDual := s.PeerExtension(), s.PeerDual()
	if s.state == nil {
		return false, false
	}
	if peerExt {
		s.state.EnableExtension()
		ext = true
	}
	if peerDual && s.state.EnableDual(s.cfg.Key, s.cfg.SSRC) {
		dual = true
	}
	return ext, dual
}

func padLen(pkt []byte) int {
	if len(pkt) == 0 || pkt[0]&0x20 == 0 {
		return 0
	}
	return int(pkt[len(pkt)-1])
}

func LooksLikeRTP(pkt []byte, compat bool) bool {
	if len(pkt) < HeaderLen+TagLen || pkt[0]>>6 != 2 {
		return false
	}
	pt := pkt[1] & 0x7f
	if pt != PTAudio && pt != PTVideo {
		return false
	}
	if comp := pkt[0]&0x10 != 0; comp {
		hdr, err := HeaderLength(pkt)
		if err != nil || len(pkt) < hdr+TagLen {
			return false
		}
	}
	return true
}
