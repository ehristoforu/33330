// Package obfs implements the RTP-shaped obfuscation layer.
//
// Two profiles are supported:
//
//	rtp-chacha  ChaCha20-Poly1305 with a 12-byte RTP header (WDTT-compatible key)
//	rtp-srtp    AES-128-CTR + HMAC-SHA1-80 with a 24-byte RTP/extension header
//
// The key is derived from the connection password. The server may accept both
// the Unitt and the WDTT HKDF salts for migration.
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
	ModeChacha = "rtp-chacha"
	ModeSRTP   = "rtp-srtp"

	HeaderLen    = 12
	ExtHeaderLen = 24
	TagLen       = 16
	MACLen       = 10

	PTAudio = 111
	PTVideo = 96

	SaltUnitt = "UNITT-WRAP-v1"
	SaltWDTT  = "WDTT-WRAP-v1"
	SaltMRTT  = "MRTT-WRAP-v1"
	SaltCSQTT = "CSQTT-WRAP-v1"
	KeyInfo   = "rtp-obfs/chacha20poly1305"
	SrtpInfo  = "rtp-obfs/srtp"
)

var (
	ErrAuth  = errors.New("obfs: authentication failed")
	ErrShort = errors.New("obfs: short packet")
	ErrMode  = errors.New("obfs: unknown mode")
)

// AllSalts — все семейства wire-совместимых клиентов. Сервер перебирает их
// при identify (порядок: сначала самые распространённые).
var AllSalts = []string{SaltWDTT, SaltMRTT, SaltCSQTT, SaltUnitt}

// SaltFor отображает имя соли из профиля в байты. Пусто = WDTT по умолчанию.
func SaltFor(name string) string {
	switch strings.ToLower(strings.TrimSpace(name)) {
	case "mrtt":
		return SaltMRTT
	case "csqtt":
		return SaltCSQTT
	case "unitt":
		return SaltUnitt
	default:
		return SaltWDTT
	}
}
// DeriveKey returns a 32-byte key. salt is one of SaltUnitt/SaltWDTT/SaltMRTT/SaltCSQTT.
func DeriveKey(password, salt string) []byte {
	if salt == "" {
		salt = SaltUnitt
	}
	r := hkdf.New(sha256.New, []byte(password), []byte(salt), []byte(KeyInfo))
	key := make([]byte, 32)
	_, _ = io.ReadFull(r, key)
	return key
}

// DeriveSRTP returns a 32-byte key for AES-CTR + HMAC.
func DeriveSRTP(password, salt string) []byte {
	if salt == "" {
		salt = SaltUnitt
	}
	r := hkdf.New(sha256.New, []byte(password), []byte(salt), []byte(SrtpInfo))
	key := make([]byte, 32)
	_, _ = io.ReadFull(r, key)
	return key
}

type Config struct {
	Key       []byte
	SRTPKey   []byte
	Mode      string
	SSRC      uint32
	PT        uint8
	Video     bool
	Padding   bool
	Compat    bool // accept WDTT salt/header on the server
}

// Session is one direction of an obfuscated flow.
type Session struct {
	cfg   Config
	aead  cipher.AEAD
	block cipher.Block
	mac   []byte
	mu    sync.Mutex
	count uint64
	init  uint16
	ts0   uint32
	replay *replayWindow
}

// Config returns a copy of the session configuration (including the resolved
// SSRC and payload type).
func (s *Session) Config() Config { return s.cfg }

func New(cfg Config) (*Session, error) {
	if cfg.Mode == "" {
		cfg.Mode = ModeChacha
	}
	if cfg.PT == 0 {
		if cfg.Video {
			cfg.PT = PTVideo
		} else {
			cfg.PT = PTAudio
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
	s.replay = newReplayWindow()
	return s, nil
}

// replayWindow drops duplicated/obsolete datagrams (see qWDTT obfs.go:
// span 4096*961 timestamp units, 8192 entries, SSRC binding).
const (
	replaySpan = uint64(4096 * 961)
	replayMax  = 8192
)

type replayWindow struct {
	mu      sync.Mutex
	seen    map[[12]byte]uint64
	ssrc    uint32
	highest uint64
	init    bool
}

func newReplayWindow() *replayWindow {
	return &replayWindow{seen: make(map[[12]byte]uint64, 4096)}
}

func replayKey(ssrc uint32, seq uint16, ts uint32) [12]byte {
	var k [12]byte
	binary.BigEndian.PutUint32(k[0:4], ssrc)
	binary.BigEndian.PutUint16(k[4:6], seq)
	binary.BigEndian.PutUint32(k[8:12], ts)
	return k
}

func (w *replayWindow) accept(ssrc uint32, seq uint16, ts uint32) bool {
	k := replayKey(ssrc, seq, ts)
	w.mu.Lock()
	defer w.mu.Unlock()
	if !w.init {
		w.ssrc = ssrc
		w.highest = uint64(ts)
		w.init = true
	} else if w.ssrc != ssrc {
		return false
	}
	if _, ok := w.seen[k]; ok {
		return false
	}
	base := w.highest &^ uint64(0xffffffff)
	ext := base | uint64(ts)
	if ext+(1<<31) < w.highest {
		ext += 1 << 32
	} else if ext > w.highest+(1<<31) && ext >= 1<<32 {
		ext -= 1 << 32
	}
	if ext+replaySpan < w.highest {
		return false
	}
	if ext > w.highest {
		w.highest = ext
	}
	if len(w.seen) >= replayMax {
		cutoff := w.highest - min(w.highest, replaySpan)
		for v, t := range w.seen {
			if t < cutoff {
				delete(w.seen, v)
			}
		}
		if len(w.seen) >= replayMax {
			return false
		}
	}
	w.seen[k] = ext
	return true
}

func min(a, b uint64) uint64 {
	if a < b {
		return a
	}
	return b
}

// Wrap encrypts one payload and returns an RTP-shaped datagram.
// Padding is always present (like qWDTT): fixed-size packets are a DPI signal.
func (s *Session) Wrap(payload []byte) ([]byte, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.count
	s.count++
	// Как в examples: ts растёт на 960 за пакет плюс дробная часть счётчика.
	seq := s.init + uint16(c)
	ts := s.ts0 + uint32(c)*960 + uint32(c>>16)
	return s.wrapLocked(seq, ts, payload)
}

// Unwrap decrypts a datagram and returns the payload.
func (s *Session) Unwrap(pkt []byte) ([]byte, error) {
	hdr, ssrc, seq, ts, err := parseHeader(pkt, s.cfg.Mode)
	if err != nil {
		return nil, err
	}
	if !s.replay.accept(ssrc, seq, ts) {
		return nil, ErrAuth
	}
	if s.cfg.Mode == ModeSRTP {
		return s.unwrapSRTP(pkt, hdr, ssrc, seq, ts)
	}
	if len(pkt) < hdr+TagLen {
		return nil, ErrShort
	}
	nonce := makeNonce(ssrc, seq, ts)
	// Формат хвоста qWDTT: последний байт = сколько байт хвоста срезать
	// (включая сам байт длины). Старый Unitt писал на 1 байт больше — принимаем
	// и его, иначе кадры от старых клиентов перестали бы проходить.
	for _, tail := range []int{padLen(pkt), padLen(pkt) + 1} {
		end := len(pkt) - tail
		if end < hdr+TagLen {
			continue
		}
		out, err := s.aead.Open(nil, nonce, pkt[hdr:end], pkt[:hdr])
		if err == nil {
			return out, nil
		}
	}
	return nil, ErrAuth
}

func (s *Session) wrapLocked(seq uint16, ts uint32, payload []byte) ([]byte, error) {
	var hdr int
	if s.cfg.Mode == ModeSRTP {
		hdr = ExtHeaderLen
	} else {
		hdr = HeaderLen
	}
	// Паддинг всегда, как в qWDTT: padTotal = 1..padMax — столько байт идёт
	// после AEAD-тега, включая последний байт-длину. Значение последнего байта
	// равно длине хвоста (у examples именно так, иначе сервер срежет тег).
	padMax := 24
	if s.cfg.Video {
		padMax = 60
	}
	padTotal := randomInt(padMax-1) + 1
	overhead := TagLen
	if s.cfg.Mode == ModeSRTP {
		overhead = MACLen
	}
	out := make([]byte, hdr+len(payload)+overhead+padTotal)
	out[0] = 0x80 | 0x20 // V=2, P=1 (padding всегда)
	out[1] = s.cfg.PT & 0x7f
	binary.BigEndian.PutUint16(out[2:4], seq)
	binary.BigEndian.PutUint32(out[4:8], ts)
	binary.BigEndian.PutUint32(out[8:12], s.cfg.SSRC)
	if hdr == ExtHeaderLen {
		out[0] |= 0x10 // RTP extension bit
		binary.BigEndian.PutUint16(out[12:14], 0xBEDE)
		binary.BigEndian.PutUint16(out[14:16], 2)
		out[16] = 0x32
		out[17], out[18], out[19] = 0, 0, 0
		out[20] = 0x51
		binary.BigEndian.PutUint16(out[21:23], seq)
		out[23] = 0
	}
	body := out[hdr : hdr+len(payload)+overhead]
	if s.cfg.Mode == ModeSRTP {
		iv := srtpIV(s.cfg.SSRC, seq, ts)
		cipher.NewCTR(s.block, iv).XORKeyStream(body[:len(payload)], payload)
		m := hmac.New(sha1.New, s.mac)
		m.Write(out[:hdr+len(payload)])
		copy(body[len(payload):], m.Sum(nil)[:MACLen])
	} else {
		nonce := makeNonce(s.cfg.SSRC, seq, ts)
		s.aead.Seal(body[:0], nonce, payload, out[:hdr])
	}
	// Случайные байты паддинга: padTotal-1 (последний байт — длина хвоста).
	if _, err := rand.Read(out[hdr+len(payload)+overhead : len(out)-1]); err != nil {
		return nil, err
	}
	out[len(out)-1] = byte(padTotal)
	return out, nil
}

func (s *Session) unwrapSRTP(pkt []byte, hdr int, ssrc uint32, seq uint16, ts uint32) ([]byte, error) {
	if len(pkt) < hdr+MACLen {
		return nil, ErrShort
	}
	// Хвост: пробуем оба формата (новый qWDTT и legacy Unitt).
	for _, tail := range []int{padLen(pkt), padLen(pkt) + 1} {
		end := len(pkt) - tail
		if end < hdr+MACLen {
			continue
		}
		bodyEnd := end - MACLen
		m := hmac.New(sha1.New, s.mac)
		m.Write(pkt[:bodyEnd])
		if !hmac.Equal(pkt[bodyEnd:end], m.Sum(nil)[:MACLen]) {
			continue
		}
		out := make([]byte, bodyEnd-hdr)
		iv := srtpIV(ssrc, seq, ts)
		cipher.NewCTR(s.block, iv).XORKeyStream(out, pkt[hdr:bodyEnd])
		return out, nil
	}
	return nil, ErrAuth
}

func parseHeader(pkt []byte, mode string) (hdr int, ssrc uint32, seq uint16, ts uint32, err error) {
	if len(pkt) < HeaderLen {
		return 0, 0, 0, 0, ErrShort
	}
	if pkt[0]>>6 != 2 {
		return 0, 0, 0, 0, ErrAuth
	}
	hdr = HeaderLen
	if mode == ModeSRTP && pkt[0]&0x10 != 0 {
		hdr = ExtHeaderLen
	}
	if len(pkt) < hdr {
		return 0, 0, 0, 0, ErrShort
	}
	seq = binary.BigEndian.Uint16(pkt[2:4])
	ts = binary.BigEndian.Uint32(pkt[4:8])
	ssrc = binary.BigEndian.Uint32(pkt[8:12])
	return hdr, ssrc, seq, ts, nil
}

// padLen возвращает значение последнего байта кадра — длину хвоста в
// байтах (включая сам байт-длину), как в qWDTT. Legacy-кадры Unitt писали
// на 1 меньше, поэтому приём пробует оба варианта (см. Unwrap).
func padLen(pkt []byte) int {
	if len(pkt) == 0 || pkt[0]&0x20 == 0 {
		return 0
	}
	return int(pkt[len(pkt)-1])
}

func makeNonce(ssrc uint32, seq uint16, ts uint32) []byte {
	n := make([]byte, 12)
	binary.BigEndian.PutUint32(n[0:4], ssrc)
	binary.BigEndian.PutUint16(n[4:6], seq)
	binary.BigEndian.PutUint32(n[8:12], ts)
	return n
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

// LooksLikeRTP is the server accept filter.
func LooksLikeRTP(pkt []byte, compat bool) bool {
	if len(pkt) < HeaderLen+TagLen || pkt[0]>>6 != 2 {
		return false
	}
	pt := pkt[1] & 0x7f
	if pt != PTAudio && pt != PTVideo {
		return false
	}
	if compat && pkt[0]&0x10 != 0 {
		if len(pkt) < ExtHeaderLen+TagLen {
			return false
		}
	}
	return true
}

// KeyID is the stable password identifier used by diagnostics and admin.
func KeyID(password string) string {
	h := sha256.Sum256([]byte("UNITT-WRAP-ID-v1\x00" + password))
	return fmt.Sprintf("%x", h[:8])
}
