package warpscan

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"strings"
)

const (
	quicVersion1       = 1
	quicInitialSize    = 1200
	quicTagSize        = 16
	quicHelloRandomLen = 32
	quicSampleEnd      = 20
	quicHeaderByteMask = 0xC0
)

var quicInitialSalt = []byte{
	0x38, 0x76, 0x2c, 0xf7, 0xf5, 0x59, 0x34, 0xb3, 0x4d, 0x17,
	0x9a, 0xe6, 0xa4, 0xc8, 0x0c, 0xad, 0xcc, 0xbb, 0x7f, 0x0a,
}

var quicSNIDomains = []string{
	"cdnjs.cloudflare.com",
	"speed.cloudflare.com",
	"about.gitlab.com",
	"osu.ppy.sh",
	"code.blender.org",
	"ozon.ru",
	"yandex.ru",
	"vk.ru",
	"mail.ru",
	"gosuslugi.ru",
	"dzen.ru",
	"wildberries.ru",
	"avito.ru",
	"www.apple.com",
	"www.google.com",
	"www.microsoft.com",
	"cdn.jsdelivr.net",
}

func randomSNI() string {
	var raw [4]byte
	if _, err := rand.Read(raw[:]); err != nil {
		return quicSNIDomains[0]
	}
	return quicSNIDomains[int(binary.LittleEndian.Uint32(raw[:]))%len(quicSNIDomains)]
}

func buildQuicI1(sni string) ([]byte, error) {
	sni = strings.TrimSpace(sni)
	if sni == "" {
		return nil, errors.New("empty sni")
	}
	dcid := make([]byte, 8)
	if _, err := rand.Read(dcid); err != nil {
		return nil, err
	}
	helloRandom := make([]byte, quicHelloRandomLen)
	if _, err := rand.Read(helloRandom); err != nil {
		return nil, err
	}
	pkn := []byte{0}
	hello := tlsClientHello(sni, helloRandom)
	frame := quicCryptoFrame(hello)
	padding := quicPaddingLength(len(frame), len(dcid), 0, 0, len(pkn), quicInitialSize, quicTagSize)
	lengthValue := len(pkn) + len(frame) + padding + quicTagSize
	header := make([]byte, 0, 7+len(dcid)+len(pkn)+2+len(quicVarint(lengthValue)))
	header = append(header, byte(quicHeaderByteMask|byte(len(pkn)-1)))
	header = append(header, 0, 0, 0, quicVersion1)
	header = append(header, byte(len(dcid)))
	header = append(header, dcid...)
	header = append(header, 0)
	header = append(header, 0)
	header = append(header, quicVarint(lengthValue)...)
	header = append(header, pkn...)

	initial := quicHMAC(quicInitialSalt, dcid)
	clientSecret := quicExpandLabel(initial, "client in", sha256.Size)
	key := quicExpandLabel(clientSecret, "quic key", 16)
	iv := quicExpandLabel(clientSecret, "quic iv", 12)
	hp := quicExpandLabel(clientSecret, "quic hp", 16)
	iv[len(iv)-len(pkn)] ^= pkn[0]

	plaintext := make([]byte, 0, len(frame)+padding)
	plaintext = append(plaintext, frame...)
	plaintext = append(plaintext, make([]byte, padding)...)

	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	ciphertext := gcm.Seal(nil, iv, plaintext, header)
	if len(ciphertext) < quicSampleEnd-len(pkn) {
		return nil, errors.New("quic packet too short for header protection")
	}
	hpBlock, err := aes.NewCipher(hp)
	if err != nil {
		return nil, err
	}
	mask := make([]byte, aes.BlockSize)
	hpBlock.Encrypt(mask, ciphertext[4-len(pkn):quicSampleEnd-len(pkn)])
	header[0] ^= mask[0] & 0x0F
	for i := range pkn {
		header[len(header)-len(pkn)+i] ^= mask[1+i]
	}
	return append(header, ciphertext...), nil
}

func tlsClientHello(sni string, random []byte) []byte {
	host := []byte(sni)
	serverName := make([]byte, 0, 3+len(host))
	serverName = binary.BigEndian.AppendUint16(serverName, uint16(len(host)+3))
	serverName = append(serverName, 0)
	serverName = binary.BigEndian.AppendUint16(serverName, uint16(len(host)))
	serverName = append(serverName, host...)

	ext := binary.BigEndian.AppendUint16(nil, 0)
	ext = binary.BigEndian.AppendUint16(ext, uint16(len(serverName)))
	ext = append(ext, serverName...)

	body := []byte{0x03, 0x03}
	body = append(body, random...)
	body = append(body, 0, 0, 0, 0)
	body = binary.BigEndian.AppendUint16(body, uint16(len(ext)))
	body = append(body, ext...)

	hello := []byte{0x01, byte(len(body) >> 16), byte(len(body) >> 8), byte(len(body))}
	return append(hello, body...)
}

func quicCryptoFrame(data []byte) []byte {
	frame := []byte{0x06, 0x00}
	frame = append(frame, quicVarint(len(data))...)
	return append(frame, data...)
}

func quicPaddingLength(payloadLen int, dcidLen int, scidLen int, tokenLen int, pknLen int, padTo int, tagLen int) int {
	baseHeaderLen := 7 + dcidLen + scidLen + quicVarintLen(tokenLen) + tokenLen + pknLen
	padding := 0
	overall := func() int {
		lengthValue := pknLen + payloadLen + padding + tagLen
		return baseHeaderLen + quicVarintLen(lengthValue) + payloadLen + padding + tagLen
	}
	if overall() < padTo {
		padding = padTo - overall()
		for padding > 0 && overall() > padTo {
			padding--
		}
		if overall() < padTo {
			padding++
		}
	}
	if pknLen+payloadLen+padding+tagLen < 20 {
		padding = 20 - pknLen - payloadLen - tagLen
	}
	return padding
}

func quicVarint(value int) []byte {
	switch {
	case value < 0x40:
		return []byte{byte(value)}
	case value < 0x4000:
		return []byte{byte(0x40 | value>>8), byte(value)}
	default:
		return []byte{byte(0x80 | value>>24), byte(value >> 16), byte(value >> 8), byte(value)}
	}
}

func quicVarintLen(value int) int {
	switch {
	case value < 0x40:
		return 1
	case value < 0x4000:
		return 2
	case value < 0x40000000:
		return 4
	default:
		return 8
	}
}

func quicHMAC(key []byte, data []byte) []byte {
	mac := hmac.New(sha256.New, key)
	_, _ = mac.Write(data)
	return mac.Sum(nil)
}

func quicExpandLabel(secret []byte, label string, length int) []byte {
	fullLabel := "tls13 " + label
	info := make([]byte, 0, 6+len(fullLabel))
	info = binary.BigEndian.AppendUint16(info, uint16(length))
	info = append(info, byte(len(fullLabel)))
	info = append(info, fullLabel...)
	info = append(info, 0, 1)
	return quicHMAC(secret, info)[:length]
}
