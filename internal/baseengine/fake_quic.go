package baseengine

func isQUICLongHeader(buf []byte) bool {
	if len(buf) < 7 || buf[0]&0x80 == 0 || buf[0]&0x40 == 0 {
		return false
	}
	ver := uint32(buf[1])<<24 | uint32(buf[2])<<16 | uint32(buf[3])<<8 | uint32(buf[4])
	if ver == 0 {
		return false
	}
	dcidLen := int(buf[5])
	if dcidLen < 1 || dcidLen > 20 || len(buf) < 7+dcidLen {
		return false
	}
	scidLen := int(buf[6+dcidLen])
	if scidLen > 20 || len(buf) < 7+dcidLen+scidLen {
		return false
	}
	return true
}

func isQUICInitial(buf []byte) bool {
	if !isQUICLongHeader(buf) {
		return false
	}
	ver := uint32(buf[1])<<24 | uint32(buf[2])<<16 | uint32(buf[3])<<8 | uint32(buf[4])
	switch ver {
	case 0x00000001, 0xff00001d, 0x51303530:
		return buf[0]&0x30 == 0x00
	case 0x6b3343cf:
		return buf[0]&0x30 == 0x10
	case 0xff000020, 0xff000021, 0xff000022:
		return buf[0]&0x30 == 0x00
	}
	return buf[0]&0x30 == 0x00
}

func isDiscordSTUN(buf []byte) bool {
	if len(buf) >= 20 && buf[4] == 0x21 && buf[5] == 0x12 && buf[6] == 0xa4 && buf[7] == 0x42 {
		return true
	}
	if len(buf) == 74 && buf[0] == 0 && (buf[1] == 1 || buf[1] == 2) && buf[2] == 0 && buf[3] == 0x46 {
		return true
	}
	return false
}

func buildQUICV2Upgrade(in []byte) []byte {
	if len(in) < 7 || in[0]&0x80 == 0 || in[0]&0x30 != 0 || in[1] != 0 || in[2] != 0 || in[3] != 0 || in[4] != 1 {
		return nil
	}
	dcidLen := int(in[5])
	if dcidLen < 8 || dcidLen > 20 || len(in) < 7+dcidLen {
		return nil
	}
	scidLen := int(in[6+dcidLen])
	if scidLen > 20 {
		return nil
	}
	cidBytes := 2 + dcidLen + scidLen
	if len(in) < 5+cidBytes {
		return nil
	}
	out := make([]byte, 1200)
	out[0] = 0xd0
	out[1] = 0x6b
	out[2] = 0x33
	out[3] = 0x43
	out[4] = 0xcf
	copy(out[5:], in[5:5+cidBytes])
	return out
}

func randomizeQUICInitial(buf []byte) {
	if len(buf) < 8 || !isQUICInitial(buf) {
		return
	}
	dcidLen := int(buf[5])
	if dcidLen > 20 || 6+dcidLen >= len(buf) {
		return
	}
	if dcidLen > 0 {
		randomBytes(buf[6 : 6+dcidLen])
	}
	scidLen := int(buf[6+dcidLen])
	if scidLen > 20 || 7+dcidLen+scidLen > len(buf) {
		return
	}
	if scidLen > 0 {
		randomBytes(buf[7+dcidLen : 7+dcidLen+scidLen])
	}
	tailOff := 7 + dcidLen + scidLen
	tail := len(buf) - tailOff
	if tail > 0 {
		rlen := tail
		if rlen > 32 {
			rlen = 32
		}
		randomBytes(buf[len(buf)-rlen:])
	}
}
