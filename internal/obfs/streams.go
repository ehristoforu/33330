package obfs

// Состояние RTP-потока: расширения заголовка, пара «голос + видео» и окно
// защиты от повторов. Перенесено из эталона qWDTT 1.5.x, где эти поля
// проверены на живом сервере.

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"sync"
	"time"

	"golang.org/x/crypto/chacha20poly1305"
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

// ErrRekey — временные метки исчерпаны, поток нужно пересоздать: повтор
// nonce недопустим.
var ErrRekey = errors.New("obfs: RTP timestamp exhausted, reconnect required")

type replayStream struct {
	ssrc    uint32
	highest uint64
	seen    map[[12]byte]uint64
}

// Replay — окно по номерам пакетов на каждый SSRC. Метки времени идут по
// медиачасам, поэтому по ним окно на высокой скорости переполнялось.
type Replay struct {
	mu      sync.Mutex
	streams []*replayStream
}

// Accept проверяет кадр целиком: SSRC, номер пакета и отсутствие повтора.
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

// Paired — пришёл второй поток пары (аудио и видео).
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
	// Второй поток допустим только если его SSRC — пара к первому.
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

// PartnerSSRC выводит SSRC второго потока из ключа сессии: сервер по паре
// узнаёт «свой» второй поток и отбрасывает чужие.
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

type videoStream struct {
	ssrc    uint32
	initSeq uint16
	base    uint32
	count   uint64
	start   time.Time
	last    int64
}

// State — состояние записи потока: счётчики, расширения, пара потоков.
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

// OfferExtension помечает первые пакеты битом marker: так мы сообщаем, что
// умеем расширения. Старый сервер бит игнорирует.
func (s *State) OfferExtension() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.ext {
		s.offer = ExtOfferPackets
	}
}

// AnnounceDual — сервер заявил, что пара потоков поддержана; пометка уйдёт,
// когда клиент перейдёт на расширения.
func (s *State) AnnounceDual() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.announce = true
}

// EnableExtension переключает запись на 24-байтный заголовок с временем по
// медиачасам. Вызывается только когда собеседник ответил расширением.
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

// EnableDual разрешает второй поток (видео) с SSRC, выведенным из ключа.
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

// Fields — поля RTP-заголовка для одного пакета.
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

// Next готовит поля заголовка для пакета длиной payloadLen.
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

// Shape решает, сколько байт паддинга добавить, и ставит marker у видео.
func Shape(cfg *Config, f *Fields, payloadLen int) (int, error) {
	if !f.Dual && (cfg.PaddingMax <= 0 || payloadLen >= PadPayloadLimit) {
		return 0, nil
	}
	var rnd [2]byte
	if _, err := rand.Read(rnd[:]); err != nil {
		return 0, err
	}
	if !f.Dual {
		return int(rnd[0]) % (cfg.PaddingMax + 1), nil
	}
	if f.Video {
		f.Marker = rnd[0]%VideoMarkerOdds == 0
		return 0, nil
	}
	wire := HeaderLenFull + payloadLen + chacha20poly1305.Overhead
	if wire >= AudioMinWire {
		return 0, nil
	}
	return AudioMinWire + int(rnd[1])%(AudioPadSpread+1) - wire, nil
}

func buildNonce(ssrc uint32, seq uint16, ts uint32) [12]byte {
	var n [12]byte
	binary.BigEndian.PutUint32(n[0:4], ssrc)
	binary.BigEndian.PutUint16(n[4:6], seq)
	binary.BigEndian.PutUint32(n[8:12], ts)
	return n
}

const (
	HeaderLenFull   = 24
	HeaderLenLegacy = 12
)

// PutHeader пишет RTP-заголовок, при необходимости с расширениями
// RFC 8285 (abs-send-time и transport-wide-cc, как у браузерного WebRTC).
func PutHeader(out []byte, f Fields, padded bool) int {
	out[0] = 0x80
	if padded {
		out[0] |= 0x20
	}
	out[1] = f.PT & 0x7F
	if f.Marker {
		out[1] |= 0x80
	}
	binary.BigEndian.PutUint16(out[2:4], f.Seq)
	binary.BigEndian.PutUint32(out[4:8], f.TS)
	binary.BigEndian.PutUint32(out[8:12], f.SSRC)
	if !f.Ext {
		return HeaderLenLegacy
	}
	out[0] |= 0x10
	out[12], out[13], out[14], out[15] = 0xbe, 0xde, 0x00, 0x02
	out[16] = 0x32
	out[17], out[18], out[19] = byte(f.Abs>>16), byte(f.Abs>>8), byte(f.Abs)
	out[20] = 0x51
	binary.BigEndian.PutUint16(out[21:23], f.TWCC)
	out[23] = 0
	return HeaderLenFull
}

// HeaderLength — реальная длина заголовка в принятом кадре.
func HeaderLength(wire []byte) (int, error) {
	if wire[0]&0x10 == 0 {
		return HeaderLenLegacy, nil
	}
	if len(wire) < HeaderLenLegacy+4 {
		return 0, errors.New("obfs: packet too short for declared extension")
	}
	return HeaderLenLegacy + 4 + 4*int(binary.BigEndian.Uint16(wire[14:16])), nil
}

// HasExtension — собеседник прислал кадр с расширениями.
func HasExtension(wire []byte) bool {
	return len(wire) > 0 && wire[0]&0x10 != 0
}

// PeerAcceptsDual — собеседник подтвердил пару потоков (расширение + marker).
func PeerAcceptsDual(wire []byte) bool {
	return len(wire) > 1 && wire[0]&0x10 != 0 && wire[1]&0x80 != 0
}

// PeerWantsExtension — собеседник умеет расширения или просит их marker-битом.
func PeerWantsExtension(wire []byte) bool {
	return len(wire) > 1 && (wire[0]&0x10 != 0 || wire[1]&0x80 != 0)
}
