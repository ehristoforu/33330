package baseengine

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	tripletMaxPerKey = 3
	tripletMaxFail   = 3
)

type StrategyTriplet struct {
	NetworkKey  string `json:"network"`
	ISPASN      string `json:"ispAsn"`
	Strategy    string `json:"strategy"`
	Score       uint64 `json:"score"`
	HandshakeMS int    `json:"handshakeMs"`
	Failures    int    `json:"failures"`
	UpdatedAt   int64  `json:"updatedAt"`
}

type TripletStore struct {
	mu      sync.Mutex
	records map[string][]StrategyTriplet
}

func NewTripletStore() *TripletStore {
	return &TripletStore{records: make(map[string][]StrategyTriplet)}
}

func tripletKey(networkKey, ispASN string) string {
	net := sanitizeTripletPart(networkKey, "default")
	asn := sanitizeTripletPart(ispASN, "unknown")
	return net + "|" + asn
}

func sanitizeTripletPart(raw, fallback string) string {
	s := strings.ToLower(strings.TrimSpace(raw))
	if s == "" {
		return fallback
	}
	if len(s) > 128 {
		s = s[:128]
	}
	return s
}

func StrategyScore(rxBytes int, totalMS int, handshakeMS int) uint64 {
	elapsed := totalMS
	if elapsed <= 0 {
		elapsed = 1
	}
	bps := uint64(rxBytes) * 8000 / uint64(elapsed)
	penalty := uint64(handshakeMS) * 40
	if bps <= penalty {
		return 1
	}
	return bps - penalty
}

func (s *TripletStore) Lookup(networkKey, ispASN string) (StrategyTriplet, bool) {
	net := sanitizeTripletPart(networkKey, "default")
	asn := sanitizeTripletPart(ispASN, "unknown")
	s.mu.Lock()
	defer s.mu.Unlock()
	if list := s.records[tripletKey(net, asn)]; len(list) > 0 {
		best := list[0]
		for _, item := range list {
			if item.Failures == 0 && (best.Failures != 0 || item.Score > best.Score) {
				best = item
			}
		}
		if best.Failures == 0 {
			return best, true
		}
	}
	if asn == "unknown" {
		return StrategyTriplet{}, false
	}
	var best StrategyTriplet
	found := false
	for key, list := range s.records {
		if !strings.HasSuffix(key, "|"+asn) {
			continue
		}
		for _, item := range list {
			if item.Failures != 0 {
				continue
			}
			if !found || item.Score > best.Score {
				best = item
				found = true
			}
		}
	}
	return best, found
}

func (s *TripletStore) RecordSuccess(rec StrategyTriplet) {
	rec.NetworkKey = sanitizeTripletPart(rec.NetworkKey, "default")
	rec.ISPASN = sanitizeTripletPart(rec.ISPASN, "unknown")
	rec.Strategy = strings.TrimSpace(rec.Strategy)
	if rec.Strategy == "" {
		return
	}
	rec.Failures = 0
	if rec.UpdatedAt == 0 {
		rec.UpdatedAt = time.Now().UnixMilli()
	}
	key := tripletKey(rec.NetworkKey, rec.ISPASN)
	s.mu.Lock()
	defer s.mu.Unlock()
	list := s.records[key]
	replaced := false
	for i := range list {
		if list[i].Strategy == rec.Strategy {
			list[i] = rec
			replaced = true
			break
		}
	}
	if !replaced {
		list = append(list, rec)
	}
	sort.SliceStable(list, func(i, j int) bool { return list[i].Score > list[j].Score })
	if len(list) > tripletMaxPerKey {
		list = list[:tripletMaxPerKey]
	}
	s.records[key] = list
}

func (s *TripletStore) RecordFailure(networkKey, ispASN, strategy string) {
	key := tripletKey(networkKey, ispASN)
	s.mu.Lock()
	defer s.mu.Unlock()
	list := s.records[key]
	out := list[:0]
	for _, item := range list {
		if item.Strategy == strategy {
			item.Failures++
		}
		if item.Failures < tripletMaxFail {
			out = append(out, item)
		}
	}
	if len(out) == 0 {
		delete(s.records, key)
		return
	}
	s.records[key] = out
}

func (s *TripletStore) Count() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	total := 0
	for _, list := range s.records {
		total += len(list)
	}
	return total
}

func (s *TripletStore) MarshalJSON() ([]byte, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return json.Marshal(s.records)
}

func (s *TripletStore) UnmarshalJSON(raw []byte) error {
	var records map[string][]StrategyTriplet
	if err := json.Unmarshal(raw, &records); err != nil {
		return err
	}
	if records == nil {
		records = make(map[string][]StrategyTriplet)
	}
	s.mu.Lock()
	s.records = records
	s.mu.Unlock()
	return nil
}

func (s *TripletStore) LoadFile(path string) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	return s.UnmarshalJSON(raw)
}

func (s *TripletStore) SaveFile(path string) error {
	raw, err := s.MarshalJSON()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}
