package baseengine

import "strings"

func appendFakeName(dst []byte, name string) []byte {
	for i := 0; i < len(name); i++ {
		c := name[i]
		switch c {
		case '*':
			const letters = "0123456789abcdefghijklmnopqrstuvwxyz"
			dst = append(dst, letters[randomInt(len(letters))])
		case '?':
			dst = append(dst, byte('a'+randomInt(26)))
		case '#':
			dst = append(dst, byte('0'+randomInt(10)))
		default:
			dst = append(dst, c)
		}
	}
	return dst
}

func copyTLSSID(dst, src []byte) {
	if len(dst) < 44 || len(src) < 44 || !isTLSClientHello(dst) || !isTLSClientHello(src) {
		return
	}
	dsid := int(dst[43])
	ssid := int(src[43])
	if dsid == 0 || dsid != ssid {
		return
	}
	if 44+dsid > len(dst) || 44+ssid > len(src) {
		return
	}
	copy(dst[44:44+dsid], src[44:44+ssid])
}

func randomizeTLS(buf []byte) {
	if len(buf) < 44 || !isTLSClientHello(buf) {
		return
	}
	sidLen := int(buf[43])
	if len(buf) < 44+sidLen+2 {
		return
	}
	randomBytes(buf[11:43])
	if sidLen > 0 {
		randomBytes(buf[44 : 44+sidLen])
	}
	skip := findExtBlock(buf)
	if skip == 0 {
		return
	}
	ksOff := findTLSExtOffset(0x0033, buf, skip)
	if ksOff == 0 || ksOff+6 > len(buf) {
		return
	}
	ksLen := int(tlsU16(buf, ksOff+2))
	ksEnd := ksOff + 4 + ksLen
	if ksLen < 2 || ksEnd > len(buf) {
		return
	}
	listLen := int(tlsU16(buf, ksOff+4))
	listEnd := ksOff + 6 + listLen
	if listEnd > ksEnd || listEnd > len(buf) {
		return
	}
	off := ksOff + 6
	for off+4 <= listEnd {
		groupLen := int(tlsU16(buf, off+2))
		if off+4+groupLen > listEnd {
			return
		}
		if groupLen > 0 {
			randomBytes(buf[off+4 : off+4+groupLen])
		}
		off += 4 + groupLen
	}
}

func synthesizeSameLengthHost(targetLen int, template string) []byte {
	tpl := template
	if tpl == "" {
		tpl = "max.ru"
	}
	tplBytes := []byte(tpl)
	if len(tplBytes) == targetLen {
		return append([]byte(nil), tplBytes...)
	}
	if len(tplBytes) > targetLen {
		return append([]byte(nil), tplBytes[len(tplBytes)-targetLen:]...)
	}
	out := make([]byte, 0, targetLen)
	pad := targetLen - len(tplBytes)
	if pad == 1 {
		out = append(out, 'm')
	} else {
		const labels = "cdnstaticmedia"
		for i := 0; i < pad-1; i++ {
			out = append(out, labels[i%len(labels)])
		}
		out = append(out, '.')
	}
	return append(out, tplBytes...)
}

func synthesizeRandomSubdomainHost(targetLen int, base string) []byte {
	clean := strings.TrimSuffix(strings.TrimSpace(base), ".")
	if clean == "" {
		clean = "google.com"
	}
	baseBytes := []byte(clean)
	if len(baseBytes) == targetLen {
		return append([]byte(nil), baseBytes...)
	}
	if len(baseBytes) > targetLen {
		return append([]byte(nil), baseBytes[len(baseBytes)-targetLen:]...)
	}
	pad := targetLen - len(baseBytes)
	out := make([]byte, 0, targetLen)
	const hexDigits = "0123456789abcdef"
	if pad == 1 {
		out = append(out, 's')
	} else {
		out = append(out, 's')
		for i := 1; i < pad-1; i++ {
			out = append(out, hexDigits[randomInt(len(hexDigits))])
		}
		out = append(out, '.')
	}
	return append(out, baseBytes...)
}

func replaceSNIInPlace(buf []byte, replacement []byte) bool {
	start, length := parseTLSHost(buf)
	if length == 0 || start+length > len(buf) || len(replacement) != length {
		return false
	}
	copy(buf[start:start+length], replacement)
	return true
}

func randomizeTLSMods(buf []byte, random bool, dupSID bool) {
	if len(buf) < 44 || !isTLSClientHello(buf) {
		return
	}
	sidLen := int(buf[43])
	if len(buf) < 44+sidLen+2 {
		return
	}
	if random {
		randomBytes(buf[11:43])
		if sidLen > 0 && !dupSID {
			randomBytes(buf[44 : 44+sidLen])
		}
	}
	skip := findExtBlock(buf)
	if skip == 0 {
		return
	}
	ksOff := findTLSExtOffset(0x0033, buf, skip)
	if ksOff == 0 || ksOff+6 > len(buf) {
		return
	}
	ksLen := int(tlsU16(buf, ksOff+2))
	ksEnd := ksOff + 4 + ksLen
	if ksLen < 2 || ksEnd > len(buf) {
		return
	}
	listLen := int(tlsU16(buf, ksOff+4))
	listEnd := ksOff + 6 + listLen
	if listEnd > ksEnd || listEnd > len(buf) {
		return
	}
	off := ksOff + 6
	for off+4 <= listEnd {
		groupLen := int(tlsU16(buf, off+2))
		if off+4+groupLen > listEnd {
			return
		}
		if groupLen > 0 {
			randomBytes(buf[off+4 : off+4+groupLen])
		}
		off += 4 + groupLen
	}
}
