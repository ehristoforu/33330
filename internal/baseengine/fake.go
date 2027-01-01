package baseengine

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
