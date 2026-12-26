package awgmode

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
)

type AwgParams struct {
	Jc   int    `json:"jc"`
	Jmin int    `json:"jmin"`
	Jmax int    `json:"jmax"`
	S1   int    `json:"s1"`
	S2   int    `json:"s2"`
	S3   int    `json:"s3"`
	S4   int    `json:"s4"`
	H1   uint32 `json:"h1"`
	H2   uint32 `json:"h2"`
	H3   uint32 `json:"h3"`
	H4   uint32 `json:"h4"`
	I1   string `json:"i1"`
	I2   string `json:"i2"`
	I3   string `json:"i3"`
	I4   string `json:"i4"`
	I5   string `json:"i5"`

	ContentPaddingAddition string `json:"contentPaddingAddition"`
	MaxHandshakeAttempts   string `json:"maxHandshakeAttempts"`
	KeepaliveTimeout       string `json:"keepaliveTimeout"`
	RejectAfterTime        string `json:"rejectAfterTime"`
	RekeyAfterTime         string `json:"rekeyAfterTime"`
	RekeyTimeout           string `json:"rekeyTimeout"`
	RandomTrailers         bool   `json:"randomTrailers"`
	DisableCookies         bool   `json:"disableCookies"`
}

type Config struct {
	Endpoint       string    `json:"endpoint"`
	AwgStealth     bool      `json:"awgStealth"`
	I1Preset       string    `json:"i1Preset"`
	PrivateKey     string    `json:"privateKey"`
	PeerPublicKey  string    `json:"peerPublicKey"`
	PresharedKey   string    `json:"presharedKey"`
	Reserved       []int     `json:"reserved"`
	AddressV4      string    `json:"addressV4"`
	AddressV6      string    `json:"addressV6"`
	MTU            int       `json:"mtu"`
	Keepalive      int       `json:"keepalive"`
	Awg            AwgParams `json:"awg"`
	Endpoints      []string  `json:"endpoints"`
	NetworkKey     string    `json:"networkKey,omitempty"`
	PhaseCachePath string    `json:"phaseCachePath,omitempty"`
}

func ParseConfig(raw []byte) (Config, error) {
	var cfg Config
	if err := json.Unmarshal(raw, &cfg); err != nil {
		return cfg, fmt.Errorf("config json: %w", err)
	}
	cfg.applyDefaults()
	if err := cfg.Validate(); err != nil {
		return cfg, err
	}
	return cfg, nil
}

func (c *Config) applyDefaults() {
	if c.Awg.H1 == 0 {
		c.Awg.H1 = 1
	}
	if c.Awg.H2 == 0 {
		c.Awg.H2 = 2
	}
	if c.Awg.H3 == 0 {
		c.Awg.H3 = 3
	}
	if c.Awg.H4 == 0 {
		c.Awg.H4 = 4
	}
}

func (c Config) endpointList() []string {
	seen := make(map[string]struct{}, len(c.Endpoints)+1)
	out := make([]string, 0, len(c.Endpoints)+1)
	add := func(ep string) {
		ep = strings.TrimSpace(ep)
		if ep == "" || !strings.Contains(ep, ":") {
			return
		}
		if _, ok := seen[ep]; ok {
			return
		}
		seen[ep] = struct{}{}
		out = append(out, ep)
	}
	add(c.Endpoint)
	for _, ep := range c.Endpoints {
		add(ep)
	}
	return out
}

func (c Config) Validate() error {
	if strings.TrimSpace(c.Endpoint) == "" || !strings.Contains(c.Endpoint, ":") {
		return fmt.Errorf("endpoint: host:port")
	}
	if _, err := keyToHex(c.PrivateKey); err != nil {
		return fmt.Errorf("privateKey: %w", err)
	}
	if _, err := keyToHex(c.PeerPublicKey); err != nil {
		return fmt.Errorf("peerPublicKey: %w", err)
	}
	if strings.TrimSpace(c.PresharedKey) != "" {
		if _, err := keyToHex(c.PresharedKey); err != nil {
			return fmt.Errorf("presharedKey: %w", err)
		}
	}
	if len(c.Reserved) != 0 && len(c.Reserved) != 3 {
		return fmt.Errorf("reserved: 3 bytes expected")
	}
	if c.Awg.Jc < 0 || c.Awg.Jc > 128 {
		return fmt.Errorf("awg.jc: 0..128")
	}
	if c.Awg.Jmin < 0 || c.Awg.Jmax < 0 || c.Awg.Jmin > 1280 || c.Awg.Jmax > 1280 {
		return fmt.Errorf("awg.jmin/jmax: 0..1280")
	}
	if c.Awg.Jmin > 0 && c.Awg.Jmax > 0 && c.Awg.Jmin > c.Awg.Jmax {
		return fmt.Errorf("awg.jmin > awg.jmax")
	}
	for name, v := range map[string]int{
		"s1": c.Awg.S1, "s2": c.Awg.S2, "s3": c.Awg.S3, "s4": c.Awg.S4,
	} {
		if v < 0 || v > 1280 {
			return fmt.Errorf("awg.%s: 0..1280", name)
		}
	}
	if c.MTU != 0 && (c.MTU < 576 || c.MTU > 1500) {
		return fmt.Errorf("mtu: 576..1500")
	}
	for name, spec := range map[string]string{
		"i1": c.Awg.I1, "i2": c.Awg.I2, "i3": c.Awg.I3, "i4": c.Awg.I4, "i5": c.Awg.I5,
	} {
		if strings.TrimSpace(spec) == "" {
			continue
		}
		if err := ValidateCPS(spec); err != nil {
			return fmt.Errorf("awg.%s: %w", name, err)
		}
	}
	return c.Awg.validateTiming()
}

func (c Config) ReservedBytes() [3]byte {
	var out [3]byte
	for i := 0; i < len(c.Reserved) && i < 3; i++ {
		if c.Reserved[i] < 0 || c.Reserved[i] > 255 {
			continue
		}
		out[i] = byte(c.Reserved[i])
	}
	return out
}

func (c Config) HasReserved() bool {
	return len(c.Reserved) == 3 && (c.Reserved[0] != 0 || c.Reserved[1] != 0 || c.Reserved[2] != 0)
}

func (c Config) ToUAPI() (string, error) {
	priv, err := keyToHex(c.PrivateKey)
	if err != nil {
		return "", err
	}
	pub, err := keyToHex(c.PeerPublicKey)
	if err != nil {
		return "", err
	}
	var b strings.Builder
	write := func(k, v string) {
		if v == "" {
			return
		}
		b.WriteString(k)
		b.WriteByte('=')
		b.WriteString(v)
		b.WriteByte('\n')
	}
	write("private_key", priv)
	write("listen_port", "0")
	writeWithDefault := func(key, value, fallback string) {
		trimmed := strings.TrimSpace(value)
		if trimmed == "" {
			trimmed = fallback
		}
		write(key, trimmed)
	}
	writeWithDefault("rekey_timeout", c.Awg.RekeyTimeout, "1")
	writeWithDefault("rekey_after_time", c.Awg.RekeyAfterTime, "110")
	writeWithDefault("max_handshake_attempts", c.Awg.MaxHandshakeAttempts, "120")
	write("keepalive_timeout", strings.TrimSpace(c.Awg.KeepaliveTimeout))
	write("reject_after_time", strings.TrimSpace(c.Awg.RejectAfterTime))
	write("content_padding_addition", strings.TrimSpace(c.Awg.ContentPaddingAddition))
	if c.Awg.RandomTrailers {
		write("random_trailers", "true")
	}
	if c.Awg.DisableCookies {
		write("disable_cookies", "true")
	}
	if !c.AwgStealth && c.Awg.Jc > 0 {
		write("jc", strconv.Itoa(c.Awg.Jc))
		write("jmin", strconv.Itoa(c.Awg.Jmin))
		write("jmax", strconv.Itoa(c.Awg.Jmax))
	}
	for _, pair := range []struct {
		key string
		val int
	}{
		{"s1", c.Awg.S1}, {"s2", c.Awg.S2}, {"s3", c.Awg.S3}, {"s4", c.Awg.S4},
	} {
		if pair.val > 0 {
			write(pair.key, strconv.Itoa(pair.val))
		}
	}
	for _, pair := range []struct {
		key string
		val uint32
	}{
		{"h1", c.Awg.H1}, {"h2", c.Awg.H2}, {"h3", c.Awg.H3}, {"h4", c.Awg.H4},
	} {
		if pair.val > 0 {
			write(pair.key, strconv.FormatUint(uint64(pair.val), 10))
		}
	}
	if !c.AwgStealth {
		for i, v := range []string{c.Awg.I1, c.Awg.I2, c.Awg.I3, c.Awg.I4, c.Awg.I5} {
			if strings.TrimSpace(v) != "" {
				write("i"+strconv.Itoa(i+1), strings.TrimSpace(v))
			}
		}
	}
	write("public_key", pub)
	if strings.TrimSpace(c.PresharedKey) != "" {
		psk, err := keyToHex(c.PresharedKey)
		if err != nil {
			return "", err
		}
		write("preshared_key", psk)
	}
	write("endpoint", strings.TrimSpace(c.Endpoint))
	write("allowed_ip", "0.0.0.0/0")
	if strings.TrimSpace(c.AddressV6) != "" {
		write("allowed_ip", "::/0")
	}
	ka := c.Keepalive
	if ka <= 0 {
		ka = 25
	}
	write("persistent_keepalive_interval", strconv.Itoa(ka))
	return b.String(), nil
}

func keyToHex(value string) (string, error) {
	clean := strings.Map(func(r rune) rune {
		if r == ' ' || r == '\t' || r == '\n' || r == '\r' {
			return -1
		}
		return r
	}, value)
	raw, err := base64.StdEncoding.DecodeString(clean)
	if err != nil {
		return "", fmt.Errorf("base64: %w", err)
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("expected 32 bytes, got %d", len(raw))
	}
	return hex.EncodeToString(raw), nil
}
