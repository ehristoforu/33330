package obfs

import (
	"crypto/rand"
	"encoding/binary"
	"sync"
	"time"

	"golang.org/x/crypto/chacha20poly1305"
)

type videoStream struct {
	ssrc    uint32
	initSeq uint16
	base    uint32
	count   uint64
	start   time.Time
	last    int64
}

type State struct {
	mu       sync.Mutex
	initSeq  uint16
	initTs   uint32
	count    uint64
	offer    int
	ext      bool
	extBase  uint32
	extStart time.Time
	extLast  int64
	frameRun int
	lastTs   uint32
	twcc     uint16
	announce bool
	marks    int
	dual     bool
	video    videoStream
}

func NewState() (*State, error) {
	var buf [14]byte
	if _, err := rand.Read(buf[:]); err != nil {
		return nil, err
	}
	initTs := binary.BigEndian.Uint32(buf[2:6])
	return &State{
		initSeq: binary.BigEndian.Uint16(buf[0:2]),
		initTs:  initTs,
		lastTs:  initTs,
		twcc:    binary.BigEndian.Uint16(buf[6:8]),
		video: videoStream{
			initSeq: binary.BigEndian.Uint16(buf[8:10]),
			base:    binary.BigEndian.Uint32(buf[10:14]),
		},
	}, nil
}

func (s *State) OfferExtension() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.ext {
		s.offer = ExtOfferPackets
	}
}

func (s *State) AnnounceDual() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.announce = true
}

func (s *State) EnableExtension() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.ext {
		return
	}
	s.ext = true
	s.offer = 0
	s.extBase = s.lastTs + 1
	s.extStart = time.Now()
	s.extLast = -1
	if s.announce {
		s.marks = ExtOfferPackets
	}
}

func (s *State) ExtensionEnabled() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.ext
}

func (s *State) EnableDual(key []byte, ssrc uint32) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.dual || !s.ext {
		return false
	}
	s.dual = true
	s.marks = ExtOfferPackets
	s.video.ssrc = PartnerSSRC(key, ssrc)
	s.video.start = time.Now()
	s.video.last = -1
	return true
}

func (s *State) DualEnabled() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.dual
}

type Fields struct {
	SSRC   uint32
	PT     uint8
	Seq    uint16
	TS     uint32
	Marker bool
	Ext    bool
	Dual   bool
	Video  bool
	Abs    uint32
	TWCC   uint16
}

func (s *State) Next(cfg *Config, payloadLen int) (Fields, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.dual && HeaderLenFull+payloadLen+chacha20poly1305.Overhead > AudioMaxWire {
		return s.nextVideo()
	}
	pt := cfg.PT
	if s.dual {
		pt = AudioPT
	}
	c := s.count
	s.count++
	f := Fields{SSRC: cfg.SSRC, PT: pt, Seq: s.initSeq + uint16(c), Dual: s.dual}
	if !s.ext {
		f.TS = s.initTs + uint32(c)*960 + uint32(c>>16)
		s.lastTs = f.TS
		if s.offer > 0 {
			s.offer--
			f.Marker = true
		}
		return f, nil
	}
	progress := int64(rtpTicks(time.Since(s.extStart), pt))
	if pt == AudioPT {
		progress -= progress % OpusFrameTicks
		if progress < s.extLast {
			progress = s.extLast
		}
		if progress == s.extLast && s.frameRun >= MaxFrameRun {
			progress += OpusFrameTicks
		}
	} else if progress <= s.extLast {
		progress = s.extLast + 1
	}
	if progress >= int64(ExtTimestampLimit) {
		return f, ErrRekey
	}
	if progress == s.extLast {
		s.frameRun++
	} else {
		s.frameRun = 1
	}
	s.extLast = progress
	f.TS = s.extBase + uint32(progress)
	s.lastTs = f.TS
	if s.marks > 0 {
		s.marks--
		f.Marker = true
	}
	s.stamp(&f)
	return f, nil
}

func (s *State) nextVideo() (Fields, error) {
	v := &s.video
	c := v.count
	v.count++
	f := Fields{SSRC: v.ssrc, PT: VideoPT, Seq: v.initSeq + uint16(c), Dual: true, Video: true}
	progress := int64(rtpTicks(time.Since(v.start), VideoPT))
	if progress <= v.last {
		progress = v.last + 1
	}
	if progress >= int64(ExtTimestampLimit) {
		return f, ErrRekey
	}
	v.last = progress
	f.TS = v.base + uint32(progress)
	s.stamp(&f)
	return f, nil
}

func (s *State) stamp(f *Fields) {
	f.Ext = true
	f.Abs = absSendTime(time.Now())
	f.TWCC = s.twcc
	s.twcc++
}

func rtpTicks(elapsed time.Duration, payloadType uint8) uint64 {
	rate := uint64(48000)
	if payloadType == VideoPT {
		rate = 90000
	}
	secs := uint64(elapsed / time.Second)
	nanos := uint64(elapsed % time.Second)
	return secs*rate + nanos*rate/uint64(time.Second)
}

func absSendTime(t time.Time) uint32 {
	frac := uint64(t.Nanosecond()) << 18 / uint64(time.Second)
	return uint32(uint64(t.Unix())<<18|frac) & 0xffffff
}
