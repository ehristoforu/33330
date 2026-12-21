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

func applyFakeTLSMods(buf []byte, mods int) {
	if len(buf) < 50 || (mods&(FakeGrease|FakePadEncap|FakeRandExt)) == 0 || !isTLSClientHello(buf) {
		return
	}
	recLen := int(tlsU16(buf, 3))
	recordEnd := recLen + 5
	if recordEnd > len(buf) {
		recordEnd = len(buf)
	}
	hsLen := int(buf[6])<<16 | int(buf[7])<<8 | int(buf[8])
	hsEnd := 9 + hsLen
	if hsEnd > recordEnd {
		hsEnd = recordEnd
	}
	pos := 43
	if pos >= hsEnd {
		return
	}
	sidLen := int(buf[pos])
	pos += 1 + sidLen
	if pos+2 > hsEnd {
		return
	}
	csLen := int(tlsU16(buf, pos))
	csStart := pos + 2
	csEnd := csStart + csLen
	if csEnd > hsEnd {
		csEnd = hsEnd
	}
	if mods&FakeGrease != 0 && csStart+2 <= csEnd {
		g := byte((randomInt(16) << 4) | 0x0A)
		if buf[csStart]&0x0F == 0x0A && buf[csStart] == buf[csStart+1] {
			buf[csStart] = g
			buf[csStart+1] = g
		}
	}
	pos = csEnd
	if pos+1 > hsEnd {
		return
	}
	compLen := int(buf[pos])
	pos += 1 + compLen
	if pos+2 > hsEnd {
		return
	}
	extTotal := int(tlsU16(buf, pos))
	pos += 2
	extEnd := pos + extTotal
	if extEnd > hsEnd {
		extEnd = hsEnd
	}
	for pos+4 <= extEnd {
		extType := tlsU16(buf, pos)
		extLen := int(tlsU16(buf, pos+2))
		dataStart := pos + 4
		dataEnd := dataStart + extLen
		if dataEnd > extEnd {
			break
		}
		if mods&FakeGrease != 0 && extType&0x0F0F == 0x0A0A && byte(extType>>8) == byte(extType) {
			g := byte((randomInt(16) << 4) | 0x0A)
			buf[pos] = g
			buf[pos+1] = g
		} else if mods&FakePadEncap != 0 && extType == 0x0015 && dataEnd > dataStart {
			randomBytes(buf[dataStart:dataEnd])
		} else if mods&FakeRandExt != 0 && extType == 0x0015 && dataEnd > dataStart+2 {
			mid := dataStart + (dataEnd-dataStart)/2
			for i := dataStart; i < mid; i++ {
				buf[i] = byte(randomInt(64)) | 0x40
			}
		}
		pos = dataEnd
	}
}

func cloneTLSWithMods(orig []byte, fakeSNI string, mods int) []byte {
	start, length := parseTLSHost(orig)
	if length == 0 || start+length > len(orig) {
		return nil
	}
	out := append([]byte(nil), orig...)
	randomizeTLSMods(out, mods&FakeRand != 0, mods&FakeDupSID != 0)
	host := fakeSNI
	if host == "" {
		host = "www.google.com"
	}
	var replacement []byte
	if mods&FakeRndSNI != 0 {
		replacement = synthesizeRandomSubdomainHost(length, host)
	} else {
		replacement = synthesizeSameLengthHost(length, host)
	}
	if len(replacement) != length {
		return nil
	}
	copy(out[start:start+length], replacement)
	applyFakeTLSMods(out, mods)
	return out
}

func buildHostFakePayload(fakeSNI string, outLen int) []byte {
	if outLen <= 0 {
		return nil
	}
	host := fakeSNI
	if host == "" {
		host = "www.google.com"
	}
	expanded := string(appendFakeName(nil, host))
	if len(expanded) >= outLen {
		return []byte(expanded[:outLen])
	}
	pad := outLen - len(expanded)
	out := make([]byte, outLen)
	copy(out[pad:], expanded)
	if pad == 1 {
		out[0] = 'a'
		return out
	}
	out[pad-1] = '.'
	labelRun := 0
	for i := 0; i < pad-1; i++ {
		if labelRun >= 12 && i+2 < pad-1 {
			out[i] = '.'
			labelRun = 0
		} else {
			out[i] = byte('a' + randomInt(26))
			labelRun++
		}
	}
	return out
}

func pickFakeSNI(g *Group) string {
	if len(g.FakeSNI) == 0 {
		return ""
	}
	return g.FakeSNI[randomInt(len(g.FakeSNI))]
}

func buildFake(g *Group, buf []byte, info *ProtoInfo, cursor, chunkLen int) []byte {
	if chunkLen <= 0 {
		return nil
	}
	if g.FakeMod&FakeHostFake != 0 && info.HostPos > 0 && cursor >= info.HostPos && cursor+chunkLen <= info.HostPos+info.HostLen {
		return buildHostFakePayload(pickFakeSNI(g), chunkLen)
	}
	template := g.FakeData
	if len(template) == 0 {
		if info.Type == ProtoHTTP {
			template = []byte(DefaultFakeHTTP)
		} else {
			template = defaultFakeTLS
		}
	}
	var fake []byte
	sni := pickFakeSNI(g)
	if g.FakeMod&FakeOrig != 0 && info.Type == ProtoHTTPS && isTLSClientHello(buf) {
		fake = cloneTLSWithMods(buf, sni, g.FakeMod)
	}
	if fake == nil {
		fake = append([]byte(nil), template...)
		if isTLSClientHello(fake) {
			host := sni
			if host == "" && g.FakeMod&FakeRndSNI != 0 {
				host = "google.com"
			}
			if host != "" {
				_, length := parseTLSHost(fake)
				if length > 0 {
					var replacement []byte
					if g.FakeMod&FakeRndSNI != 0 {
						replacement = synthesizeRandomSubdomainHost(length, host)
					} else {
						replacement = synthesizeSameLengthHost(length, host)
					}
					if replaceSNIInPlace(fake, replacement) {
						if g.FakeMod&FakeRand != 0 {
							randomizeTLSMods(fake, true, g.FakeMod&FakeDupSID != 0)
						}
						applyFakeTLSMods(fake, g.FakeMod)
					} else if changed, ok := changeSNI(fake, sni); ok {
						fake = changed
					}
				}
			} else if g.FakeMod&FakeRand != 0 {
				randomizeTLSMods(fake, true, g.FakeMod&FakeDupSID != 0)
			}
		}
	}
	if g.FakeMod&FakeDupSID != 0 && info.Type == ProtoHTTPS && isTLSClientHello(fake) {
		copyTLSSID(fake, buf)
	}
	if g.FakeTLSSize > 0 && isTLSClientHello(fake) {
		fake = padTLSClientHello(fake, g.FakeTLSSize)
	}
	if g.TLSPad > 0 && info.Type == ProtoHTTPS && isTLSClientHello(fake) {
		fake = padTLSClientHello(fake, g.TLSPad)
	}
	return fake
}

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

func hostMatches(hosts []string, host string) bool {
	if len(hosts) == 0 {
		return true
	}
	if host == "" {
		return false
	}
	h := strings.ToLower(strings.TrimSuffix(host, "."))
	for _, d := range hosts {
		if h == d || strings.HasSuffix(h, "."+d) {
			return true
		}
	}
	return false
}
