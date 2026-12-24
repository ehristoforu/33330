package baseengine

import (
	"errors"
	"net"
	"os"
	"path/filepath"
	"testing"
)

type timeoutErr struct{}

func (timeoutErr) Error() string   { return "i/o timeout" }
func (timeoutErr) Timeout() bool   { return true }
func (timeoutErr) Temporary() bool { return true }

var _ net.Error = timeoutErr{}

func TestClassifyBlock(t *testing.T) {
	if got := ClassifyBlock(ProbeSample{Err: timeoutErr{}}); got != BlockSNIBlackhole {
		t.Fatalf("timeout = %s", got)
	}
	if got := ClassifyBlock(ProbeSample{Err: errors.New("connection reset by peer")}); got != BlockSNIReset {
		t.Fatalf("reset = %s", got)
	}
	if got := ClassifyBlock(ProbeSample{Reply: []byte{0x15, 0x03, 0x03, 0x00, 0x02, 0x02, 0x28}}); got != BlockTLSAlert {
		t.Fatalf("alert = %s", got)
	}
	if got := ClassifyBlock(ProbeSample{Reply: []byte("HTTP/1.1 403 Forbidden\r\n\r\n")}); got != BlockHTTPRedirect {
		t.Fatalf("http = %s", got)
	}
	if got := ClassifyBlock(ProbeSample{Err: errors.New("network is unreachable")}); got != BlockOffline {
		t.Fatalf("offline = %s", got)
	}
	ok := make([]byte, 1000)
	ok[0] = 0x16
	if got := ClassifyBlock(ProbeSample{Reply: ok, RxBytes: 5000, TotalMS: 100}); got != BlockNone {
		t.Fatalf("clean = %s", got)
	}
}

func TestSafeTTLAndSynthesize(t *testing.T) {
	if SafeTTLCap(124, false) != 4 || SafeTTLCap(70, false) != 5 || SafeTTLCap(0, true) != 4 || SafeTTLCap(0, false) != 5 {
		t.Fatal("ttl cap mismatch")
	}
	dsl := SynthesizeCascade(TSPUProfile{BlockKind: BlockSNIReset, MeasuredTTL: 124, Shaper16KB: true, PQTLSOk: true})
	for _, part := range []string{"--split 1+s", "--fake -1", "--ttl 4", "--wssize", "--drop-sack", "--tls-minor 3"} {
		if !containsSub(dsl, part) {
			t.Fatalf("dsl missing %q: %s", part, dsl)
		}
	}
	cfg, err := ParseConfig(splitArgs(dsl))
	if err != nil || len(cfg.Groups) == 0 {
		t.Fatalf("dsl parse: %v", err)
	}
}

func containsSub(s, sub string) bool {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return true
		}
	}
	return false
}

func splitArgs(dsl string) []string {
	var out []string
	cur := ""
	for _, r := range dsl {
		if r == ' ' {
			if cur != "" {
				out = append(out, cur)
				cur = ""
			}
			continue
		}
		cur += string(r)
	}
	if cur != "" {
		out = append(out, cur)
	}
	return out
}

func TestTripletStoreAndPersistence(t *testing.T) {
	s := NewTripletStore()
	if StrategyScore(100000, 1000, 100) != 796000 {
		t.Fatalf("score = %d", StrategyScore(100000, 1000, 100))
	}
	s.RecordSuccess(StrategyTriplet{NetworkKey: "wifi", ISPASN: "AS123", Strategy: "--split 1+s", Score: 100})
	s.RecordSuccess(StrategyTriplet{NetworkKey: "wifi", ISPASN: "AS123", Strategy: "--disorder 1", Score: 200})
	best, ok := s.Lookup("wifi", "AS123")
	if !ok || best.Strategy != "--disorder 1" {
		t.Fatalf("lookup = %+v %v", best, ok)
	}
	if _, ok := s.Lookup("lte", "AS123"); !ok {
		t.Fatal("asn fallback missing")
	}
	for i := 0; i < 3; i++ {
		s.RecordFailure("wifi", "AS123", "--disorder 1")
	}
	best, ok = s.Lookup("wifi", "AS123")
	if !ok || best.Strategy != "--split 1+s" {
		t.Fatalf("after failures = %+v %v", best, ok)
	}
	path := filepath.Join(t.TempDir(), "triplets.json")
	if err := s.SaveFile(path); err != nil {
		t.Fatalf("save: %v", err)
	}
	if _, err := os.Stat(path); err != nil {
		t.Fatalf("stat: %v", err)
	}
	restored := NewTripletStore()
	if err := restored.LoadFile(path); err != nil {
		t.Fatalf("load: %v", err)
	}
	if got, ok := restored.Lookup("wifi", "AS123"); !ok || got.Strategy != "--split 1+s" {
		t.Fatalf("restored lookup = %+v %v", got, ok)
	}
}

func TestGenomeLearner(t *testing.T) {
	l := NewStrategyGenomeLearner("--split 1+s")
	if d := l.Evaluate(LearnerSample{Ok: true, RxBytes: 500, TotalMS: 20000}); d.Action != LearnerAnti16KB {
		t.Fatalf("shaper action = %s", d.Action)
	}
	l.Reset("--split 1+s")
	if d := l.Evaluate(LearnerSample{Ok: false}); d.Action != LearnerMutate {
		t.Fatalf("first fail = %s", d.Action)
	}
	l.Evaluate(LearnerSample{Ok: false})
	if d := l.Evaluate(LearnerSample{Ok: false}); d.Action != LearnerAnti16KB {
		t.Fatalf("third fail = %s", d.Action)
	}
	if d := l.Evaluate(LearnerSample{Ok: false}); d.Action != LearnerEscalateWarp {
		t.Fatalf("fourth fail = %s", d.Action)
	}
	l.Recover()
	if l.failures != 0 || l.escalated {
		t.Fatal("recover failed")
	}
}
