package warpscan

import (
	"context"
	"errors"
	"math/rand"
	"strings"
	"sync"
	"time"
)

const (
	defaultTunnelJobs   = 10
	maxTunnelJobs       = 24
	hostsPerSubnet      = 5
	portSampleCount     = 12
	extendedSampleCount = 4
	i1WorkingThreshold  = 50
	defaultJunkMinFloor = 10
	defaultJunkSpanMin  = 20
)

var wgPoolsV4 = []string{
	"8.6.112.",
	"8.34.70.",
	"8.34.146.",
	"8.35.211.",
	"8.39.125.",
	"8.39.204.",
	"8.39.214.",
	"8.47.69.",
	"162.159.192.",
	"162.159.195.",
	"188.114.96.",
	"188.114.97.",
	"188.114.98.",
	"188.114.99.",
}

var primaryWarpPorts = []int{2408, 500, 1701, 4500}

var extendedWarpPorts = []int{
	854, 859, 864, 878, 880, 890, 891, 894, 903, 908,
	928, 934, 939, 942, 943, 945, 946, 955, 968, 987,
	988, 1002, 1010, 1014, 1018, 1070, 1074, 1180, 1387, 1843,
	2371, 2506, 3138, 3476, 3581, 3854, 4177, 4198, 4233, 5279,
	5956, 7103, 7152, 7156, 7281, 7559, 8319, 8742, 8854, 8886,
}

type Progress struct {
	Phase     string
	Profile   string
	Completed int
	Total     int
	Found     int
}

type Outcome struct {
	Results   []Result
	I1        string
	Profile   string
	JunkCount int
	JunkMin   int
	JunkMax   int
}

type Config struct {
	Candidates    []string       `json:"candidates"`
	Endpoints     []string       `json:"endpoints"`
	PrivateKey    string         `json:"privateKey"`
	PeerPublicKey string         `json:"peerPublicKey,omitempty"`
	Reserved      []int          `json:"reserved,omitempty"`
	TimeoutMs     int            `json:"timeoutMs"`
	Concurrency   int            `json:"concurrency"`
	Probes        int            `json:"probes"`
	JunkCount     int            `json:"junkCount"`
	JunkMin       int            `json:"junkMin"`
	JunkMax       int            `json:"junkMax"`
	Progress      func(Progress) `json:"-"`
}

type scanSettings struct {
	privateKey    []byte
	peerPublicKey []byte
	reserved      [3]byte
	timeout       time.Duration
	extendedWait  time.Duration
	jobs          int
	junkCount     int
	junkMin       int
	junkMax       int
	rng           *rand.Rand
	progress      *progressReporter
	bestResults   []Result
	selectedI1    string
	selectedName  string
}

type progressReporter struct {
	mu   sync.Mutex
	emit func(Progress)
}

func (p *progressReporter) report(phase string, profile string, completed int, total int, found int) {
	if p == nil || p.emit == nil {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.emit(Progress{Phase: phase, Profile: profile, Completed: completed, Total: total, Found: found})
}

func Scan(ctx context.Context, cfg Config) ([]Result, error) {
	outcome, err := ScanReport(ctx, cfg)
	if err != nil {
		return nil, err
	}
	return outcome.Results, nil
}

func ScanReport(ctx context.Context, cfg Config) (Outcome, error) {
	privateKey, err := decodeKey(cfg.PrivateKey, "privateKey")
	if err != nil {
		return Outcome{}, err
	}
	peerRaw := strings.TrimSpace(cfg.PeerPublicKey)
	if peerRaw == "" {
		peerRaw = defaultPeerPublicKey
	}
	peerPublicKey, err := decodeKey(peerRaw, "peerPublicKey")
	if err != nil {
		return Outcome{}, err
	}
	seed, err := randomUint32()
	if err != nil {
		seed = 1
	}
	rng := rand.New(rand.NewSource(int64(seed)))
	sc := &scanSettings{
		privateKey:    privateKey,
		peerPublicKey: peerPublicKey,
		reserved:      reservedBytes(cfg.Reserved),
		timeout:       time.Duration(clamp(cfg.TimeoutMs, 2000, 100, maxTimeoutMs)) * time.Millisecond,
		jobs:          clamp(cfg.Concurrency, defaultTunnelJobs, 1, maxTunnelJobs),
		rng:           rng,
		progress:      &progressReporter{emit: cfg.Progress},
	}
	sc.extendedWait = sc.timeout
	if sc.extendedWait > 1000*time.Millisecond {
		sc.extendedWait = 1000 * time.Millisecond
	}
	sc.junkCount, sc.junkMin, sc.junkMax = junkParameters(cfg, rng)
	explicit := uniqueCandidates(cfg.Candidates)
	if len(explicit) > 0 {
		results := scanExplicit(ctx, cfg, sc, explicit)
		return Outcome{
			Results:   results,
			JunkCount: sc.junkCount,
			JunkMin:   sc.junkMin,
			JunkMax:   sc.junkMax,
		}, nil
	}
	hosts := buildHosts(cfg.Endpoints, rng)
	if len(hosts) == 0 {
		return Outcome{}, errors.New("empty candidate list")
	}
	results := scanWarpscout(ctx, cfg, sc, hosts)
	return Outcome{
		Results:   results,
		I1:        sc.selectedI1,
		Profile:   sc.selectedName,
		JunkCount: sc.junkCount,
		JunkMin:   sc.junkMin,
		JunkMax:   sc.junkMax,
	}, nil
}

func reservedBytes(raw []int) [3]byte {
	var out [3]byte
	for i := 0; i < len(raw) && i < 3; i++ {
		if raw[i] < 0 || raw[i] > 255 {
			continue
		}
		out[i] = byte(raw[i])
	}
	return out
}

func junkParameters(cfg Config, rng *rand.Rand) (int, int, int) {
	count := cfg.JunkCount
	if count <= 0 {
		count = 4 + rng.Intn(3)
	}
	count = clamp(count, 4, 0, 32)
	minimum := cfg.JunkMin
	if minimum <= 0 {
		minimum = defaultJunkMinFloor + rng.Intn(41)
	}
	minimum = clamp(minimum, defaultJunkMinFloor, 0, 1200)
	maximum := cfg.JunkMax
	if maximum <= 0 {
		maximum = minimum + defaultJunkSpanMin + rng.Intn(81)
	}
	maximum = clamp(maximum, minimum+defaultJunkSpanMin, minimum, 1400)
	return count, minimum, maximum
}
