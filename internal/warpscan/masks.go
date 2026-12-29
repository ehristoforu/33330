package warpscan

import (
	"crypto/rand"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"strconv"
	"strings"
)

var i1Hosts = []string{
	"www.apple.com",
	"www.google.com",
	"www.microsoft.com",
	"cdn.jsdelivr.net",
}

type i1Profile struct {
	name  string
	build func() (string, error)
}

func defaultI1Profiles() []i1Profile {
	return []i1Profile{
		{name: "default", build: func() (string, error) { return "<b 0x" + warpscoutStaticI1Hex + ">", nil }},
		{name: "dns", build: buildDNSI1Spec},
		{name: "quic", build: buildQuicI1Spec},
		{name: "sip", build: buildSIPI1Spec},
		{name: "stun", build: buildSTUNI1Spec},
	}
}

func buildSpec(packet []byte, err error) (string, error) {
	if err != nil {
		return "", err
	}
	if len(packet) == 0 {
		return "", fmt.Errorf("empty i1 packet")
	}
	return "<b 0x" + hex.EncodeToString(packet) + ">", nil
}

func buildQuicI1Spec() (string, error) {
	return buildSpec(buildQuicI1(pickHost()))
}

func buildDNSI1Spec() (string, error) {
	return buildSpec(buildDNSI1())
}

func buildSIPI1Spec() (string, error) {
	return buildSpec(buildSIPI1())
}

func buildSTUNI1Spec() (string, error) {
	return buildSpec(buildSTUNI1())
}

func specBytes(spec string) []byte {
	clean := strings.TrimSpace(spec)
	if strings.HasPrefix(clean, "<b 0x") && strings.HasSuffix(clean, ">") {
		if raw, err := hex.DecodeString(clean[5 : len(clean)-1]); err == nil {
			return raw
		}
	}
	return []byte(clean)
}

func pickHost() string {
	return i1Hosts[randomIndex(len(i1Hosts))]
}

func randomIndex(n int) int {
	if n <= 1 {
		return 0
	}
	value, err := randomUint32()
	if err != nil {
		return 0
	}
	return int(value % uint32(n))
}

func buildDNSI1() ([]byte, error) {
	domain := pickHost()
	qname, err := dnsQName(domain)
	if err != nil {
		return nil, err
	}
	txid, err := randomUint32()
	if err != nil {
		return nil, err
	}
	padLen := 60 + randomIndex(121)
	packet := make([]byte, 0, 12+len(qname)+4+11+4+padLen)
	packet = append(packet, byte(txid>>8), byte(txid), 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01)
	packet = append(packet, qname...)
	packet = append(packet, 0x00, 0x01, 0x00, 0x01)
	packet = append(packet,
		0x00,
		0x00, 0x29,
		0x10, 0x00,
		0x00, 0x00, 0x00, 0x00,
		byte((padLen+4)>>8), byte(padLen+4),
		0x00, 0x0c,
		byte(padLen>>8), byte(padLen),
	)
	packet = append(packet, make([]byte, padLen)...)
	return packet, nil
}

func dnsQName(domain string) ([]byte, error) {
	if domain == "" || len(domain) > 253 {
		return nil, fmt.Errorf("invalid dns name %q", domain)
	}
	out := make([]byte, 0, len(domain)+2)
	labelStart := 0
	for i := 0; i <= len(domain); i++ {
		if i < len(domain) && domain[i] != '.' {
			continue
		}
		label := domain[labelStart:i]
		if len(label) == 0 || len(label) > 63 {
			return nil, fmt.Errorf("invalid dns label in %q", domain)
		}
		out = append(out, byte(len(label)))
		out = append(out, label...)
		labelStart = i + 1
	}
	return append(out, 0), nil
}

func buildSIPI1() ([]byte, error) {
	host := pickHost()
	var rnd [8]byte
	if _, err := rand.Read(rnd[:]); err != nil {
		return nil, err
	}
	branch := hex.EncodeToString(rnd[:])
	tag := binary.BigEndian.Uint32(rnd[4:8])
	callID := fmt.Sprintf("%d@pc33.atlanta.com", binary.BigEndian.Uint32(rnd[0:4]))
	viaHost := fmt.Sprintf("192.168.%d.%d", 1+int(rnd[0])%254, 2+int(rnd[1])%252)
	cseq := 10000 + int(binary.BigEndian.Uint16(rnd[2:4]))%90000
	text := "OPTIONS sip:" + host + " SIP/2.0\r\n" +
		"Via: SIP/2.0/UDP " + viaHost + ":5060;branch=z9hG4bK" + branch + "\r\n" +
		"Max-Forwards: 70\r\n" +
		"To: <sip:" + host + ">\r\n" +
		"From: <sip:alice@" + host + ">;tag=" + strconv.FormatUint(uint64(tag), 10) + "\r\n" +
		"Call-ID: " + callID + "\r\n" +
		"CSeq: " + strconv.Itoa(cseq) + " OPTIONS\r\n" +
		"Contact: <sip:alice@" + host + ">\r\n" +
		"Content-Type: application/sdp\r\n" +
		"Content-Length: 0\r\n\r\n"
	return []byte(text), nil
}

func buildSTUNI1() ([]byte, error) {
	softwareLen := 16 + 4*randomIndex(5)
	attrLen := 4 + softwareLen
	packet := make([]byte, 0, 20+attrLen)
	packet = append(packet, 0x00, 0x01, byte(attrLen>>8), byte(attrLen), 0x21, 0x12, 0xA4, 0x42)
	tx := make([]byte, 12)
	if _, err := rand.Read(tx); err != nil {
		return nil, err
	}
	packet = append(packet, tx...)
	packet = append(packet, 0x80, 0x22, byte(softwareLen>>8), byte(softwareLen))
	software := make([]byte, softwareLen)
	if _, err := rand.Read(software); err != nil {
		return nil, err
	}
	packet = append(packet, software...)
	return packet, nil
}
