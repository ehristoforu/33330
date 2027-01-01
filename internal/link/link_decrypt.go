package link

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"

	"github.com/framecraft/framecraft/internal/config"
)

func encryptQuery(seed, plain string) ([]byte, error) {
	key := sha256.Sum256([]byte(seed))
	block, err := aes.NewCipher(key[:])
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}
	return gcm.Seal(nonce, nonce, []byte(plain), nil), nil
}

func fromEncryptedQuery(raw, prefix, seed, salt string) (config.Profile, error) {
	var p config.Profile
	blob, err := unb64(raw[len(prefix):])
	if err != nil {
		return p, err
	}
	key := sha256.Sum256([]byte(seed))
	block, err := aes.NewCipher(key[:])
	if err != nil {
		return p, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return p, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if len(blob) < len(nonce) {
		return p, errors.New("link: short")
	}
	copy(nonce, blob[:len(nonce)])
	plain, err := gcm.Open(nil, nonce, blob[len(nonce):], nil)
	if err != nil {
		return p, errors.New("link: cannot decrypt legacy link")
	}
	q, err := url.ParseQuery(strings.ReplaceAll(string(plain), "+", "%2B"))
	if err != nil {
		return p, err
	}
	p.Name = q.Get("name")
	hostport := q.Get("host")
	port := atoi(q.Get("peer"), 46000)
	if h, pp, err := net.SplitHostPort(hostport); err == nil {
		hostport, port = h, atoi(pp, port)
	}
	p.Server = config.Server{Host: hostport, Port: port, Password: q.Get("password")}
	p.Carrier = config.CarrierTurn
	p.Provider = config.ProviderVKAnon
	p.AuthMode = "hashes"
	p.WrapSalt = salt
	p.Invite = strings.ReplaceAll(q.Get("hashes"), "+", ",")
	if q.Get("max") != "" {
		p.Provider = config.ProviderMAX
		p.AuthMode = "account"
		p.Invite = q.Get("max")
	}
	if q.Get("jitsi") != "" {
		p.Provider = config.ProviderJitsi
		p.AuthMode = "room"
		p.Invite = q.Get("jitsi")
	}
	if p.AuthMode == "" {
		p.AuthMode = "hashes"
	}
	switch prefix {
	case "mrtt://":
		p.Protocol = config.ProtocolMRTT
	case "csqtt://":
		p.Protocol = config.ProtocolCSQTT
	default:
		p.Protocol = config.ProtocolQWDTT
	}
	p.Method = config.MethodRaw
	p.Mode = config.ModeRaw
	p.Defaults()
	return p, nil
}

func splitPeer(s string, def int) (string, int) {
	s = strings.TrimSpace(s)
	if s == "" {
		return "", def
	}
	if h, p, err := net.SplitHostPort(s); err == nil {
		return h, atoi(p, def)
	}
	return s, def
}

func atoi(s string, def int) int {
	n, err := strconv.Atoi(strings.TrimSpace(s))
	if err != nil || n <= 0 || n > 65535 {
		return def
	}
	return n
}

func first(v ...string) string {
	for _, s := range v {
		if s != "" {
			return s
		}
	}
	return ""
}

func str(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	if v == nil {
		return ""
	}
	return fmt.Sprint(v)
}
