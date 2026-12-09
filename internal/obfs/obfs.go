package obfs

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha1"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"strings"
	"sync"

	"golang.org/x/crypto/chacha20poly1305"
	"golang.org/x/crypto/hkdf"
)

const (
	ModeChacha  = "rtp-chacha"
	ModeSRTP    = "rtp-srtp"
	ModeUnified = "rtp-unified"

	HeaderLen    = 12
	ExtHeaderLen = 24
	TagLen       = 16
	MACLen       = 10

	PTAudio = 111
	PTVideo = 96

	SaltFrameCraft = "FRAMECRAFT-WRAP-v1"
	SaltWDTT       = "WDTT-WRAP-v1"
	SaltMRTT       = "MRTT-WRAP-v1"
	SaltCSQTT      = "CSQTT-WRAP-v1"
	KeyInfo        = "rtp-obfs/chacha20poly1305"
	SrtpInfo       = "rtp-obfs/srtp"
)

var (
	ErrAuth  = errors.New("obfs: authentication failed")
	ErrShort = errors.New("obfs: short packet")
	ErrMode  = errors.New("obfs: unknown mode")
)

var AllSalts = []string{SaltWDTT, SaltMRTT, SaltCSQTT, SaltFrameCraft}

func SaltFor(name string) string {
	switch strings.ToLower(strings.TrimSpace(name)) {
	case "mrtt":
		return SaltMRTT
	case "csqtt":
		return SaltCSQTT
	case "framecraft":
		return SaltFrameCraft
	default:
		return SaltWDTT
	}
}

func DeriveKey(password, salt string) []byte {
	if salt == "" {
		salt = SaltFrameCraft
	}
	r := hkdf.New(sha256.New, []byte(password), []byte(salt), []byte(KeyInfo))
	key := make([]byte, 32)
	_, _ = io.ReadFull(r, key)
	return key
}

func DeriveSRTP(password, salt string) []byte {
	if salt == "" {
		salt = SaltFrameCraft
	}
	r := hkdf.New(sha256.New, []byte(password), []byte(salt), []byte(SrtpInfo))
	key := make([]byte, 32)
	_, _ = io.ReadFull(r, key)
	return key
}

type Config struct {
	Key        []byte
	SRTPKey    []byte
	Mode       string
	SSRC       uint32
	PT         uint8
	Video      bool
	Padding    bool
	PaddingMax int
	Compat     bool
	Unified    bool
	Announce   bool
}

type Session struct {
	cfg   Config
	aead  cipher.AEAD
	block cipher.Block
	mac   []byte

	state  *State
	replay *Replay

	mu        sync.Mutex
	count     uint64
	init      uint16
	ts0       uint32
	peerExt   bool
	peerDual  bool
	peerMutex sync.Mutex
	writer    *Session
}

func (s *Session) Config() Config { return s.cfg }

func New(cfg Config) (*Session, error) {
	if cfg.Mode == "" || cfg.Mode == ModeUnified {
		cfg.Mode = ModeChacha
	}
	if cfg.PT == 0 {
		if cfg.Video {
			cfg.PT = PTVideo
		} else {
			cfg.PT = PTAudio
		}
	}
	if cfg.PaddingMax <= 0 {
		cfg.PaddingMax = 24
		if cfg.Video {
			cfg.PaddingMax = 60
		}
	}
	if cfg.SSRC == 0 {
		var b [4]byte
		if _, err := rand.Read(b[:]); err == nil {
			cfg.SSRC = binary.BigEndian.Uint32(b[:])
		} else {
			cfg.SSRC = 0x554e4954
		}
	}
	s := &Session{cfg: cfg}
	var err error
	switch cfg.Mode {
	case ModeChacha:
		if len(cfg.Key) != 32 {
			return nil, fmt.Errorf("obfs: key must be 32 bytes, got %d", len(cfg.Key))
		}
		s.aead, err = chacha20poly1305.New(cfg.Key)
		if err != nil {
			return nil, err
		}
	case ModeSRTP:
		if len(cfg.SRTPKey) != 32 {
			return nil, fmt.Errorf("obfs: srtp key must be 32 bytes, got %d", len(cfg.SRTPKey))
		}
		s.block, err = aes.NewCipher(cfg.SRTPKey[:16])
		if err != nil {
			return nil, err
		}
		s.mac = cfg.SRTPKey[16:32]
	default:
		return nil, ErrMode
	}
	var b [2]byte
	_, _ = rand.Read(b[:])
	s.init = binary.BigEndian.Uint16(b[:])
	s.ts0 = cfg.SSRC
	s.replay = &Replay{}
	if cfg.Mode == ModeChacha {
		if s.state, err = NewState(); err != nil {
			return nil, err
		}
	}
	return s, nil
}

func (s *Session) OfferExtension() {
	if s.state != nil {
		s.state.OfferExtension()
	}
}

func (s *Session) AnnounceDual() {
	if s.state != nil {
		s.state.AnnounceDual()
	}
}

func (s *Session) EnableExtension() {
	if s.state != nil {
		s.state.EnableExtension()
	}
}

func (s *Session) EnableDual() bool {
	if s.state == nil {
		return false
	}
	if !s.cfg.Unified && !s.cfg.Announce {
		return false
	}
	return s.state.EnableDual(s.cfg.Key, s.cfg.SSRC)
}

func (s *Session) Link(writer *Session) { s.writer = writer }

func (s *Session) follow() {
	w := s.writer
	if w == nil {
		return
	}
	if s.PeerExtension() {
		w.EnableExtension()
	}
	if s.PeerDual() {
		w.EnableDual()
	}
}

func (s *Session) DualEnabled() bool {
	return s.state != nil && s.state.DualEnabled()
}

func (s *Session) PeerExtension() bool {
	s.peerMutex.Lock()
	defer s.peerMutex.Unlock()
	return s.peerExt
}

func (s *Session) PeerDual() bool {
	s.peerMutex.Lock()
	defer s.peerMutex.Unlock()
	return s.peerDual
}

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

func padLen(pkt []byte) int {
	if len(pkt) == 0 || pkt[0]&0x20 == 0 {
		return 0
	}
	return int(pkt[len(pkt)-1])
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

func KeyID(password string) string {
	h := sha256.Sum256([]byte("FRAMECRAFT-WRAP-ID-v1\x00" + password))
	return fmt.Sprintf("%x", h[:8])
}
