package obfs

import (
	"crypto/rand"
	"encoding/binary"
	"errors"

	"golang.org/x/crypto/chacha20poly1305"
)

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

func HeaderLength(wire []byte) (int, error) {
	if wire[0]&0x10 == 0 {
		return HeaderLenLegacy, nil
	}
	if len(wire) < HeaderLenLegacy+4 {
		return 0, errors.New("obfs: packet too short for declared extension")
	}
	return HeaderLenLegacy + 4 + 4*int(binary.BigEndian.Uint16(wire[14:16])), nil
}

func HasExtension(wire []byte) bool {
	return len(wire) > 0 && wire[0]&0x10 != 0
}

func PeerAcceptsDual(wire []byte) bool {
	return len(wire) > 1 && wire[0]&0x10 != 0 && wire[1]&0x80 != 0
}

func PeerWantsExtension(wire []byte) bool {
	return len(wire) > 1 && (wire[0]&0x10 != 0 || wire[1]&0x80 != 0)
}
