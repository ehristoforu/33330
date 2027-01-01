package obfs

import (
	"encoding/binary"
	"errors"
	mrand "math/rand/v2"
	"sync"
)

// mediaPresets are the H.264-over-RTP (payload type, 90 kHz timestamp step) pairs of the Phobos fork.
var mediaPresets = [][2]int{
	{96, 3000}, {96, 3600}, {96, 3750}, {96, 1500}, {96, 6000},
	{97, 3000}, {97, 3600}, {97, 4500}, {97, 9000}, {97, 18000},
	{98, 3000}, {98, 3600}, {98, 3750}, {98, 1500}, {98, 6000},
	{99, 3000}, {99, 3600}, {100, 3000}, {100, 1500}, {100, 3750},
	{102, 3000}, {102, 1500}, {102, 3600}, {104, 3000}, {104, 1500},
	{106, 3000}, {106, 3750}, {108, 3000}, {108, 1500}, {110, 3000},
	{112, 3000}, {112, 3600}, {114, 3000}, {114, 1500}, {116, 3000},
	{118, 3000}, {119, 3000}, {120, 3000}, {122, 3000}, {123, 3000},
	{124, 3000}, {125, 3000}, {125, 1500}, {126, 3000}, {127, 3000},
	{127, 1500}, {127, 3750}, {96, 1502}, {96, 3003}, {97, 3753},
}

type mediaConfig struct {
	pt     byte
	ssrc   uint32
	tsStep uint16
}

func newMediaConfig(pt int, ssrc uint32, clock int) (mediaConfig, error) {
	if pt < 0 || pt > 127 || clock < 0 || clock > 1000 {
		return mediaConfig{}, errors.New("media options out of range")
	}
	c := mediaConfig{pt: byte(pt), ssrc: ssrc}
	if clock > 0 {
		c.tsStep = uint16(90000 / clock)
	}
	return c, nil
}

// rtpState is one direction of a MEDIA stream: sequence, timestamp and SSRC as a camera would send them.
type rtpState struct {
	access sync.Mutex
	init   bool
	seq    uint16
	ts     uint32
	ssrc   uint32
	step   uint32
	pt     byte
}

func (s *rtpState) header(c mediaConfig, out []byte) {
	s.access.Lock()
	if !s.init {
		s.seq, s.ts = uint16(mrand.Uint32()), mrand.Uint32()
		s.ssrc = c.ssrc
		for s.ssrc == 0 {
			s.ssrc = mrand.Uint32()
		}
		preset := mediaPresets[mrand.IntN(len(mediaPresets))]
		s.pt, s.step = byte(preset[0]), uint32(preset[1])
		if c.pt != 0 {
			s.pt = c.pt
		}
		if c.tsStep != 0 {
			s.step = uint32(c.tsStep)
		}
		s.init = true
	}
	seq, ts := s.seq, s.ts
	s.seq++
	s.ts += s.step
	s.access.Unlock()
	out[0] = 0x80
	out[1] = 0x80 | s.pt&0x7F
	binary.BigEndian.PutUint16(out[2:], seq)
	binary.BigEndian.PutUint32(out[4:], ts)
	binary.BigEndian.PutUint32(out[8:], s.ssrc)
}
