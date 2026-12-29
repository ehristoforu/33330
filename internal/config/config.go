package config

import (
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

const (
	ModeRaw   = "raw"
	ModeSocks = "socks"
	ModeDTLS  = "dtls"

	CarrierDirect   = "direct"
	CarrierTurn     = "turn"
	CarrierS3       = "s3"
	CarrierWebRTC   = "webrtc"
	CarrierYadocs   = "room-yadocs"
	CarrierBoards   = "room-boards"
	CarrierMailru   = "room-mailru"
	CarrierCups     = "room-cups"
	CarrierAvito    = "room-avito"
	CarrierVolga    = "room-volga"
	CarrierOneme    = "oneme"
	CarrierTelemost = "telemost"

	ProviderVK      = "vk"
	ProviderVKAnon  = "vk-anon"
	ProviderVKTeams = "vk-teams"
	ProviderOK      = "ok"
	ProviderMAX     = "max"
	ProviderJitsi   = "jitsi"
	ProviderManual  = "manual"

	ProtocolQWDTT      = "qwdtt"
	ProtocolCSQTT      = "csqtt"
	ProtocolOLCRTC     = "olcrtc"
	ProtocolOpenFlux   = "openflux"
	ProtocolOpenFluxK  = "openfluxkey"
	ProtocolWDTTPlus   = "wdttplus"
	ProtocolFreeTurn   = "freeturn"
	ProtocolMRTT       = "mrtt"
	ProtocolDNSTT      = "dnstt"
	ProtocolVayDNS     = "vaydns"
	ProtocolSlipstream = "slipstream"
	ProtocolMasterDNS  = "masterdns"
	ProtocolStormDNS   = "stormdns"
	ProtocolCottenDNS  = "cottendns"
	ProtocolSoar       = "soar"
	ProtocolSlipnet    = "slipnet"
	ProtocolS3Bypass   = "s3bypass"
	ProtocolAIVPN      = "aivpn"
	ProtocolSSTP       = "sstp"
	ProtocolJorey      = "jorey"
	ProtocolToTS       = "tots"

	MethodRaw    = "raw"
	MethodDTLS   = "dtls"
	MethodWG     = "wg"
	MethodSocks  = "socks"
	MethodWS     = "ws"
	MethodTurn   = "turn"
	MethodS3     = "s3"
	MethodWebRTC = "webrtc"
	MethodProbe  = "probe"
)

type Profile struct {
	ID            string      `json:"id"`
	Name          string      `json:"name"`
	Server        Server      `json:"server"`
	Carrier       string      `json:"carrier"`
	Provider      string      `json:"provider"`
	AuthMode      string      `json:"authMode,omitempty"`
	Invite        string      `json:"invite,omitempty"`
	Protocol      string      `json:"protocol,omitempty"`
	Method        string      `json:"method,omitempty"`
	CarrierConfig string      `json:"carrierConfig,omitempty"`
	Mode          string      `json:"mode"`
	Obfs          string      `json:"obfs,omitempty"`
	WrapSalt      string      `json:"wrapSalt,omitempty"`
	Workers       int         `json:"workers,omitempty"`
	Transport     string      `json:"transport,omitempty"`
	DNS           []string    `json:"dns,omitempty"`
	MTU           int         `json:"mtu,omitempty"`
	Room          RoomConfig  `json:"room,omitempty"`
	S3            S3Config    `json:"s3,omitempty"`
	VKAccessToken string      `json:"vkAccessToken,omitempty"`
	MAXToken      string      `json:"maxToken,omitempty"`
	JitsiRoom     string      `json:"jitsiRoom,omitempty"`
	TurnURLs      []string    `json:"turnUrls,omitempty"`
	TurnUser      string      `json:"turnUser,omitempty"`
	TurnPass      string      `json:"turnPass,omitempty"`
	SplitTunnel   SplitTunnel `json:"splitTunnel,omitempty"`
}

type Server struct {
	Host     string `json:"host"`
	Port     int    `json:"port"`
	RawPort  int    `json:"rawPort,omitempty"`
	Password string `json:"password"`
	Name     string `json:"name,omitempty"`
}

type RoomConfig struct {
	URL      string `json:"url,omitempty"`
	RoomID   string `json:"roomId,omitempty"`
	Token    string `json:"token,omitempty"`
	UserID   string `json:"userId,omitempty"`
	Nickname string `json:"nickname,omitempty"`
}

type S3Config struct {
	Endpoint  string `json:"endpoint"`
	Region    string `json:"region"`
	Bucket    string `json:"bucket"`
	Prefix    string `json:"prefix,omitempty"`
	AccessKey string `json:"accessKey"`
	SecretKey string `json:"secretKey"`
	SessionID string `json:"sessionId,omitempty"`
}

type SplitTunnel struct {
	Mode     string   `json:"mode,omitempty"`
	Packages []string `json:"packages,omitempty"`
	CIDRs    []string `json:"cidrs,omitempty"`
}

type AppSettings struct {
	Theme            string `json:"theme,omitempty"`
	AutoConnect      bool   `json:"autoConnect,omitempty"`
	BlockIPv6        bool   `json:"blockIPv6,omitempty"`
	KillSwitch       bool   `json:"killSwitch,omitempty"`
	LogLevel         string `json:"logLevel,omitempty"`
	KeepAliveSeconds int    `json:"keepAliveSeconds,omitempty"`
}

type AppConfig struct {
	Version      int           `json:"version"`
	ActiveID     string        `json:"activeId,omitempty"`
	Settings     AppSettings   `json:"settings,omitempty"`
	Profiles     []Profile     `json:"profiles"`
	ManagedHosts []ManagedHost `json:"managedHosts,omitempty"`
}

type ManagedHost struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Host        string `json:"host"`
	SSHPort     int    `json:"sshPort"`
	SSHUser     string `json:"sshUser"`
	SSHPassword string `json:"sshPassword,omitempty"`
	SSHKey      string `json:"sshKey,omitempty"`
	HostPin     string `json:"hostPin,omitempty"`
	AdminPort   int    `json:"adminPort,omitempty"`
	AdminToken  string `json:"adminToken,omitempty"`
	AdminPin    string `json:"adminPin,omitempty"`
	DtlsPort    int    `json:"dtlsPort,omitempty"`
	RawPort     int    `json:"rawPort,omitempty"`
	Password    string `json:"password,omitempty"`
	Version     string `json:"version,omitempty"`
	Kind        string `json:"kind,omitempty"`
	Extra       string `json:"extra,omitempty"`
	SudoPass    string `json:"sudoPassword,omitempty"`
	KeyPass     string `json:"keyPassword,omitempty"`
	Installed   bool   `json:"installed,omitempty"`
	ProfileLink string `json:"profileLink,omitempty"`
}

type ServerConfig struct {
	Version        int      `json:"version"`
	Name           string   `json:"name,omitempty"`
	Listen         string   `json:"listen"`
	RawListen      string   `json:"rawListen"`
	DTLSListen     string   `json:"dtlsListen,omitempty"`
	AdminListen    string   `json:"adminListen,omitempty"`
	AdminTokenFile string   `json:"adminTokenFile,omitempty"`
	AdminCert      string   `json:"adminCert,omitempty"`
	AdminKey       string   `json:"adminKey,omitempty"`
	DNS            []string `json:"dns"`
	Subnet         string   `json:"subnet"`
	TunName        string   `json:"tunName"`
	MTU            int      `json:"mtu"`
	PublicHost     string   `json:"publicHost,omitempty"`
	DiagKey        string   `json:"diagKey,omitempty"`
	ObfsCompat     bool     `json:"obfsCompat"`
	Access         []Access `json:"access"`
	S3             S3Config `json:"s3,omitempty"`
	AccessFile     string   `json:"accessFile,omitempty"`
	LogLevel       string   `json:"logLevel,omitempty"`
}

type Access struct {
	ID         string            `json:"id"`
	Label      string            `json:"label,omitempty"`
	Password   string            `json:"password"`
	ExpiresAt  int64             `json:"expiresAt,omitempty"`
	MaxDevices int               `json:"maxDevices,omitempty"`
	Disabled   bool              `json:"disabled,omitempty"`
	Devices    map[string]Device `json:"devices,omitempty"`
	UpBytes    int64             `json:"upBytes,omitempty"`
	DownBytes  int64             `json:"downBytes,omitempty"`
	Protocols  []string          `json:"protocols,omitempty"`
	Methods    []string          `json:"methods,omitempty"`
}

type Device struct {
	ID       string `json:"id"`
	IP       string `json:"ip"`
	LastSeen int64  `json:"lastSeen,omitempty"`
}

func (p *Profile) Defaults() {
	if p.Protocol == "" {
		p.Protocol = ProtocolQWDTT
	}
	if p.Method == "" {
		p.Method = MethodRaw
	}
	if p.Mode == "" {
		p.Mode = ModeRaw
	}
	if p.Carrier == "" {
		p.Carrier = CarrierTurn
	}
	if p.Provider == "" {
		p.Provider = ProviderVK
	}
	if p.AuthMode == "" {
		switch p.Provider {
		case ProviderVKAnon:
			p.AuthMode = "hashes"
		case ProviderOK:
			p.AuthMode = "guest"
		case ProviderJitsi:
			p.AuthMode = "room"
		case ProviderVKTeams:
			p.AuthMode = "guest"
		default:
			p.AuthMode = "account"
		}
	}
	if p.Obfs == "" {
		p.Obfs = "rtp-chacha"
	}
	if p.Workers <= 0 {
		p.Workers = 9
	}
	if p.MTU <= 0 {
		p.MTU = 1280
	}
	if p.Server.Port == 0 {
		p.Server.Port = 56000
	}
	if p.Server.RawPort == 0 {
		p.Server.RawPort = 56003
	}
	if len(p.DNS) == 0 {
		p.DNS = []string{"1.1.1.1", "1.0.0.1"}
	}
}

func (c *ServerConfig) Defaults() {
	if c.Version == 0 {
		c.Version = 1
	}
	if c.Listen == "" {
		c.Listen = "0.0.0.0:56000"
	}
	if c.RawListen == "" {
		c.RawListen = "0.0.0.0:56003"
	}
	if len(c.DNS) == 0 {
		c.DNS = []string{"1.1.1.1", "1.0.0.1"}
	}
	if c.Subnet == "" {
		c.Subnet = "10.77.0.0/16"
	}
	if c.TunName == "" {
		c.TunName = "framecraft0"
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	if c.AccessFile == "" {
		c.AccessFile = "access.json"
	}
}

func (c *ServerConfig) Validate() error {
	if _, _, err := net.SplitHostPort(c.Listen); err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	if c.RawListen != "" {
		if _, _, err := net.SplitHostPort(c.RawListen); err != nil {
			return fmt.Errorf("rawListen: %w", err)
		}
	}
	_, ipnet, err := net.ParseCIDR(c.Subnet)
	if err != nil {
		return fmt.Errorf("subnet: %w", err)
	}
	if ones, bits := ipnet.Mask.Size(); bits != 32 || ones > 30 {
		return errors.New("subnet must be IPv4 /16 or smaller")
	}
	for i := range c.Access {
		if c.Access[i].Password == "" {
			return fmt.Errorf("access[%d]: empty password", i)
		}
	}
	return nil
}

func (c *ServerConfig) AccessPath(dir string) string {
	if filepath.IsAbs(c.AccessFile) {
		return c.AccessFile
	}
	return filepath.Join(dir, c.AccessFile)
}

func LoadServer(path string) (*ServerConfig, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var c ServerConfig
	if err := json.Unmarshal(b, &c); err != nil {
		return nil, err
	}
	c.Defaults()
	if err := c.Validate(); err != nil {
		return nil, err
	}
	return &c, nil
}

func Save(path string, v any) error {
	b, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, append(b, '\n'), 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func ParsePort(s string, def int) int {
	s = strings.TrimSpace(s)
	if s == "" {
		return def
	}
	if n, err := strconv.Atoi(s); err == nil && n > 0 && n < 65536 {
		return n
	}
	if _, p, err := net.SplitHostPort(s); err == nil {
		if n, err := strconv.Atoi(p); err == nil {
			return n
		}
	}
	return def
}
