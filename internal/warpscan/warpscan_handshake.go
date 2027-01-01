package warpscan

import (
	"crypto/hmac"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"fmt"
	"hash"
	"strings"
	"time"

	"golang.org/x/crypto/blake2s"
	"golang.org/x/crypto/chacha20poly1305"
	"golang.org/x/crypto/curve25519"
)

func buildInitiation(privateKey []byte, peerPublicKey []byte, senderIndex uint32, reserved [3]byte) ([]byte, error) {
	ephemeralPrivate := make([]byte, 32)
	if _, err := rand.Read(ephemeralPrivate); err != nil {
		return nil, err
	}
	return buildInitiationWithReserved(privateKey, peerPublicKey, ephemeralPrivate, senderIndex, reserved)
}

func buildInitiationWith(privateKey []byte, peerPublicKey []byte, ephemeralPrivate []byte, senderIndex uint32) ([]byte, error) {
	return buildInitiationWithReserved(privateKey, peerPublicKey, ephemeralPrivate, senderIndex, [3]byte{})
}

func buildInitiationWithReserved(privateKey []byte, peerPublicKey []byte, ephemeralPrivate []byte, senderIndex uint32, reserved [3]byte) ([]byte, error) {
	staticPublic, err := curve25519.X25519(privateKey, curve25519.Basepoint)
	if err != nil {
		return nil, err
	}
	ephemeralPublic, err := curve25519.X25519(ephemeralPrivate, curve25519.Basepoint)
	if err != nil {
		return nil, err
	}
	chainingKey := hashParts(construction)
	handshakeHash := hashParts(chainingKey[:], identifier)
	handshakeHash = hashParts(handshakeHash[:], peerPublicKey)
	chainingKey = kdf1(chainingKey[:], ephemeralPublic)
	handshakeHash = hashParts(handshakeHash[:], ephemeralPublic)
	es, err := curve25519.X25519(ephemeralPrivate, peerPublicKey)
	if err != nil {
		return nil, err
	}
	chainingKey, key := kdf2(chainingKey[:], es)
	encryptedStatic, err := aeadSeal(key[:], staticPublic, handshakeHash[:])
	if err != nil {
		return nil, err
	}
	handshakeHash = hashParts(handshakeHash[:], encryptedStatic)
	ss, err := curve25519.X25519(privateKey, peerPublicKey)
	if err != nil {
		return nil, err
	}
	_, key = kdf2(chainingKey[:], ss)
	encryptedTimestamp, err := aeadSeal(key[:], tai64n(), handshakeHash[:])
	if err != nil {
		return nil, err
	}
	message := make([]byte, initiationSize)
	binary.LittleEndian.PutUint32(message[0:4], messageTypeInitiation)
	message[1] = reserved[0]
	message[2] = reserved[1]
	message[3] = reserved[2]
	binary.LittleEndian.PutUint32(message[4:8], senderIndex)
	copy(message[8:40], ephemeralPublic)
	copy(message[40:88], encryptedStatic)
	copy(message[88:116], encryptedTimestamp)
	macKey := hashParts(labelMac1, peerPublicKey)
	mac1, err := keyedHash128(macKey[:], message[:116])
	if err != nil {
		return nil, err
	}
	copy(message[116:132], mac1)
	return message, nil
}

func tai64n() []byte {
	now := time.Now()
	out := make([]byte, 12)
	const tai64Epoch = uint64(0x400000000000000a)
	binary.BigEndian.PutUint64(out[0:8], tai64Epoch+uint64(now.Unix()))
	binary.BigEndian.PutUint32(out[8:12], uint32(now.Nanosecond()))
	return out
}

func kdf1(chainingKey []byte, input []byte) [32]byte {
	prk := hmacSum(chainingKey, input)
	return hmacSum(prk[:], []byte{1})
}

func kdf2(chainingKey []byte, input []byte) ([32]byte, [32]byte) {
	prk := hmacSum(chainingKey, input)
	first := hmacSum(prk[:], []byte{1})
	secondInput := append(append([]byte{}, first[:]...), 2)
	second := hmacSum(prk[:], secondInput)
	return first, second
}

func hmacSum(key []byte, data []byte) [32]byte {
	mac := hmac.New(func() hash.Hash {
		h, err := blake2s.New256(nil)
		if err != nil {
			panic(err)
		}
		return h
	}, key)
	_, _ = mac.Write(data)
	var out [32]byte
	copy(out[:], mac.Sum(nil))
	return out
}

func hashParts(parts ...[]byte) [32]byte {
	h, err := blake2s.New256(nil)
	if err != nil {
		panic(err)
	}
	for _, part := range parts {
		_, _ = h.Write(part)
	}
	var out [32]byte
	copy(out[:], h.Sum(nil))
	return out
}

func keyedHash128(key []byte, data []byte) ([]byte, error) {
	h, err := blake2s.New128(key)
	if err != nil {
		return nil, err
	}
	_, _ = h.Write(data)
	return h.Sum(nil), nil
}

func aeadSeal(key []byte, plaintext []byte, additionalData []byte) ([]byte, error) {
	aead, err := chacha20poly1305.New(key)
	if err != nil {
		return nil, err
	}
	return aead.Seal(nil, zeroNonce, plaintext, additionalData), nil
}

func decodeKey(raw string, name string) ([]byte, error) {
	clean := strings.TrimSpace(raw)
	if clean == "" {
		return nil, fmt.Errorf("%s is empty", name)
	}
	key, err := base64.StdEncoding.DecodeString(clean)
	if err != nil {
		return nil, fmt.Errorf("%s is not valid base64: %w", name, err)
	}
	if len(key) != 32 {
		return nil, fmt.Errorf("%s must be 32 bytes", name)
	}
	return key, nil
}
