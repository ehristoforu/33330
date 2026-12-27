package baseengine

import "net/netip"

const (
	ProtoTCP     = 1
	ProtoUDP     = 2
	ProtoHTTP    = 4
	ProtoHTTPS   = 8
	ProtoIPv4    = 16
	ProtoQUIC    = 64
	ProtoDiscord = 128
)

const (
	OffsetEnd       = 1
	OffsetMid       = 2
	OffsetRand      = 4
	OffsetSNI       = 8
	OffsetHost      = 16
	OffsetStart     = 32
	OffsetSLD       = 64
	OffsetMidSLD    = 128
	OffsetSLDStart  = 256
	OffsetHeaderEnd = 512
	OffsetPacketMid = 1024
)

const (
	PartNone = iota
	PartSplit
	PartDisorder
	PartOOB
	PartDisOOB
	PartFake
)

const (
	FakeRand     = 1
	FakeOrig     = 2
	FakeDupSID   = 4
	FakeHostFake = 8
	FakeGrease   = 16
	FakePadEncap = 32
	FakeRndSNI   = 64
	FakeRandExt  = 128
)

const (
	HTTPHostMix = 1
	HTTPRMMix   = 2
	HTTPDomain  = 4
	HTTPUnixEOL = 8
)

const (
	DetectHTTP = 1
	DetectTLS  = 2
	DetectTO   = 8
	DetectConn = 16
)

const (
	AutoOnReconn = 1
	AutoNoReconn = 2
	AutoSort     = 4
)

const (
	DefaultTTL        = 8
	DefaultBufferSize = 16384
	DefaultMaxOpen    = 512
	DefaultAwaitInt   = 2
	DefaultFakeTLS    = "FgMBAgABAAH8AwMDX28s7RMi+Nyy8mBILXJmb1fdE50bN9z6Ni66+ZKZOiD53wwuilWJgjFjGu+ovghYp6NaGNOWXwRctGKvidcPiwA+EwITAxMBwCzAMACfzKnMqMyqwCvALwCewCTAKABrwCPAJwBnwArAFAA5wAnAEwAzAJ0AnAA9ADwANQAvAP8BAAF1AAAAFgAUAAARd3d3Lndpa2lwZWRpYS5vcmcACwAEAwABAgAKABYAFAAdABcAHgAZABgBAAEBAQIBAwEEABAADgAMAmgyCGh0dHAvMS4xABYAAAAXAAAAMQAAAA0AKgAoBAMFAwYDCAcICAgJCAoICwgECAUIBgQBBQEGAQMDAwEDAgQCBQIGAgArAAkIAwQDAwMCAwEALQACAQEAMwAmACQAHQAgEYy4jOiKCJAe7hnZ3ejUBrHR4qvgFmPW3NqEpLhL+w4AFQCsAAAAAAAA"
	DefaultFakeHTTP   = "GET / HTTP/1.1\r\nHost: www.wikipedia.org\r\n\r\n"
)

type Part struct {
	Mode   int
	Pos    int64
	Repeat int
	Stride int
	Flag   int
}

type Group struct {
	ID             int
	Proto          int
	PortFrom       uint16
	PortTo         uint16
	Hosts          []string
	Detect         int
	AutoLevel      int
	Parts          []Part
	TLSRec         []Part
	TLSMinorSet    bool
	TLSMinor       byte
	TTL            int
	TTLSet         bool
	UDPTTL         int
	DisorderTTL    int
	OOBChar        byte
	FakeData       []byte
	FakeData2      []byte
	FakeSNI        []string
	FakeMod        int
	FakeTLSSize    int
	FakeOffset     Part
	ModHTTP        int
	TLSRecActive   bool
	TLSPad         int
	DropSack       bool
	Rcvbuf         int
	RcvbufRestore  int
	MSS            int
	DropQuic       bool
	QuicUpgrade    bool
	QuicRand       bool
	UDPFake        int
	UDPFake2       int
	UDPPadInc      int
	UDPPadMin      int
	UDPPadMax      int
	AutoTTLDelta   int
	AutoTTLMin     int
	AutoTTLMax     int
	RST            bool
	HostFakeSplit  bool
	HFSDisorder    bool
	HFSAnchor      int
	HFSChunks      int
	HFSNoFake1     bool
	HFSNoFake2     bool
	HFSSNI         string
	WSSize         bool
	WSSizeClamp    int
	WSSizeRestore  int
	MethodEOL      bool
	Circular       bool
	CircularFails  int
	CircularCdSecs int
	Promote        bool
	HRR            bool
	TimeoutMS      int
	HandshakeCap   int
	Ports          []uint16
	Bind           bool
	BindAddr       string
	Rounds         [2]int
	Comment        string
}

func newGroup(id int) *Group {
	return &Group{
		ID:            id,
		UDPTTL:        -1,
		OOBChar:       'a',
		RcvbufRestore: 262144,
		AutoTTLMin:    3,
		AutoTTLMax:    12,
		HFSChunks:     2,
	}
}

type Config struct {
	ListenIP          string
	ListenPort        int
	Groups            []*Group
	TimeoutMS         int
	TCPToBytesLim     int
	TLSTimeoutMS      int
	TLSToCountLim     int
	TLSToBytesLim     int
	DefTTL            int
	BufSize           int
	MaxOpen           int
	WaitSend          bool
	AwaitInt          int
	Resolve           bool
	IPv6              bool
	UDP               bool
	HostCache         bool
	HostCacheFile     string
	Circular          bool
	CacheTTL          int
	AutoReconnect     bool
	BindIP            string
	Debug             int
	TFOMode           bool
	UDPRedirect       map[string]string
	Warnings          []string
	TunSock           string
	MTU               int
	DNSServers        []string
	DoHURL            string
	DoHIP             string
	WarpConfig        string
	WarpSplitDomains  []string
	WarpBypassDomains []string
	WarpYoutube       bool
	DirectDomains     []string
	DirectRUDomains   bool
	YouTubeProxyIP    netip.Addr
	AIDNSIP           netip.Addr
	GameDNSIP         netip.Addr
	DNSNoFallback     bool
	DoHPort           int
	DoTPort           int
	RaceGroups        bool
	DomainRules       []DomainRule
}

func defaultConfig() *Config {
	return &Config{
		ListenIP:     "0.0.0.0",
		ListenPort:   1080,
		DefTTL:       64,
		BufSize:      DefaultBufferSize,
		MaxOpen:      DefaultMaxOpen,
		AwaitInt:     DefaultAwaitInt,
		Resolve:      true,
		IPv6:         true,
		UDP:          true,
		UDPRedirect:  make(map[string]string),
		MTU:          1500,
		TLSTimeoutMS: 2500,
	}
}
