package baseengine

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
