package baseengine

type LearnerAction string

const (
	LearnerNone         LearnerAction = "none"
	LearnerAnti16KB     LearnerAction = "anti16kb"
	LearnerMutate       LearnerAction = "mutate"
	LearnerEscalateWarp LearnerAction = "warp"
)

type LearnerSample struct {
	Ok          bool
	RxBytes     int
	TotalMS     int
	HandshakeMS int
	ConsecFails int
}

type LearnerDecision struct {
	Action     LearnerAction
	Generation int
	Reason     string
}

type StrategyGenomeLearner struct {
	base        string
	generation  int
	failures    int
	escalated   bool
	shaperSeen  bool
	anti16KB    bool
	warpEscalar int
}

func NewStrategyGenomeLearner(base string) *StrategyGenomeLearner {
	return &StrategyGenomeLearner{base: base, warpEscalar: 4}
}

func (l *StrategyGenomeLearner) Base() string {
	return l.base
}

func (l *StrategyGenomeLearner) Evaluate(sample LearnerSample) LearnerDecision {
	if sample.Ok {
		l.failures = 0
		if l.escalated && sample.RxBytes > 0 {
			l.escalated = false
		}
		if sample.RxBytes > 0 && sample.TotalMS > 0 && sample.RxBytes <= 16384 && !l.shaperSeen {
			rate := sample.RxBytes * 1000 / sample.TotalMS
			if rate > 0 && rate < 32 {
				l.shaperSeen = true
				l.anti16KB = true
				l.generation++
				return LearnerDecision{Action: LearnerAnti16KB, Generation: l.generation, Reason: "16kb shaper"}
			}
		}
		return LearnerDecision{Action: LearnerNone, Generation: l.generation}
	}
	l.failures++
	if sample.ConsecFails > l.failures {
		l.failures = sample.ConsecFails
	}
	if l.failures >= l.warpEscalar && !l.escalated {
		l.escalated = true
		return LearnerDecision{Action: LearnerEscalateWarp, Generation: l.generation, Reason: "consecutive failures"}
	}
	if l.failures == 1 {
		l.generation++
		return LearnerDecision{Action: LearnerMutate, Generation: l.generation, Reason: "probe failure"}
	}
	if l.failures >= 3 && !l.anti16KB {
		l.anti16KB = true
		l.generation++
		return LearnerDecision{Action: LearnerAnti16KB, Generation: l.generation, Reason: "persistent failures"}
	}
	return LearnerDecision{Action: LearnerNone, Generation: l.generation}
}

func (l *StrategyGenomeLearner) Recover() {
	l.failures = 0
	l.escalated = false
}

func (l *StrategyGenomeLearner) Reset(base string) {
	l.base = base
	l.generation = 0
	l.failures = 0
	l.escalated = false
	l.shaperSeen = false
	l.anti16KB = false
}
