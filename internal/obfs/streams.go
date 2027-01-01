package obfs

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"sync"
)

const (
	ReplayWindowPackets    = uint64(4096)
	ReplayWindowMaxEntries = 8192
	ExtOfferPackets        = 10
	ExtTimestampLimit      = uint32(1 << 31)
	PadPayloadLimit        = 1000
	AudioPT                = 111
	VideoPT                = 96
	AudioMaxWire           = 300
	AudioMinWire           = 100
	AudioPadSpread         = 50
	VideoMarkerOdds        = 8
	OpusFrameTicks         = 960
	MaxFrameRun            = 1 << 16
)

var ErrRekey = errors.New("obfs: RTP timestamp exhausted, reconnect required")

type replayStream struct {
	ssrc    uint32
	highest uint64
	seen    map[[12]byte]uint64
}

type Replay struct {
	mu      sync.Mutex
	streams []*replayStream
}

func (w *Replay) Accept(key, wire []byte) bool {
	if len(wire) < HeaderLen {
		return false
	}
	ssrc := binary.BigEndian.Uint32(wire[8:12])
	seq := binary.BigEndian.Uint16(wire[2:4])
	ts := binary.BigEndian.Uint32(wire[4:8])
	nonce := buildNonce(ssrc, seq, ts)
	w.mu.Lock()
	defer w.mu.Unlock()
	s := w.stream(key, ssrc, seq)
	if s == nil {
		return false
	}
	return s.accept(nonce, seq)
}

func (w *Replay) Paired() bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	return len(w.streams) == 2
}

func (w *Replay) stream(key []byte, ssrc uint32, seq uint16) *replayStream {
	for _, s := range w.streams {
		if s.ssrc == ssrc {
			return s
		}
	}
	switch len(w.streams) {
	case 0:
	case 1:
		first := w.streams[0].ssrc
		if ssrc != PartnerSSRC(key, first) && PartnerSSRC(key, ssrc) != first {
			return nil
		}
	default:
		return nil
	}
	s := &replayStream{highest: 1<<32 | uint64(seq), seen: make(map[[12]byte]uint64, 4096)}
	s.ssrc = ssrc
	w.streams = append(w.streams, s)
	return s
}

func (s *replayStream) accept(nonce [12]byte, seq uint16) bool {
	if _, ok := s.seen[nonce]; ok {
		return false
	}
	index := s.highest&^0xffff | uint64(seq)
	if index+(1<<15) < s.highest {
		index += 1 << 16
	} else if index > s.highest+(1<<15) {
		index -= 1 << 16
	}
	if index+ReplayWindowPackets < s.highest {
		return false
	}
	if index > s.highest {
		s.highest = index
	}
	if len(s.seen) >= ReplayWindowMaxEntries {
		cutoff := s.highest - ReplayWindowPackets
		for value, idx := range s.seen {
			if idx < cutoff {
				delete(s.seen, value)
			}
		}
		if len(s.seen) >= ReplayWindowMaxEntries {
			return false
		}
	}
	s.seen[nonce] = index
	return true
}

func PartnerSSRC(key []byte, ssrc uint32) uint32 {
	mac := hmac.New(sha256.New, key)
	var b [4]byte
	binary.BigEndian.PutUint32(b[:], ssrc)
	mac.Write([]byte("rtp-video-ssrc"))
	mac.Write(b[:])
	partner := binary.BigEndian.Uint32(mac.Sum(nil))
	if partner == ssrc {
		partner ^= 1
	}
	return partner
}
