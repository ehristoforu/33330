package obfs

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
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

func KeyID(password string) string {
	h := sha256.Sum256([]byte("FRAMECRAFT-WRAP-ID-v1\x00" + password))
	return fmt.Sprintf("%x", h[:8])
}
