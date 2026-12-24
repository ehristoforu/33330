package baseengine

import (
	"encoding/json"
	"sync"
	"time"
)

const flowInspectorCap = 64

type FlowRecord struct {
	Host      string `json:"host"`
	IP        string `json:"ip"`
	Port      int    `json:"port"`
	Transport string `json:"transport"`
	Action    string `json:"action"`
	GroupID   int    `json:"groupId"`
	TimeMs    int64  `json:"timeMs"`
}

type flowInspector struct {
	mu   sync.Mutex
	ring []FlowRecord
}

func newFlowInspector() *flowInspector {
	return &flowInspector{ring: make([]FlowRecord, 0, flowInspectorCap)}
}

func (f *flowInspector) record(rec FlowRecord) {
	if f == nil {
		return
	}
	if rec.TimeMs == 0 {
		rec.TimeMs = time.Now().UnixMilli()
	}
	f.mu.Lock()
	if len(f.ring) >= flowInspectorCap {
		copy(f.ring, f.ring[1:])
		f.ring[len(f.ring)-1] = rec
	} else {
		f.ring = append(f.ring, rec)
	}
	f.mu.Unlock()
}

func (f *flowInspector) snapshot(limit int) []FlowRecord {
	if f == nil {
		return nil
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	n := len(f.ring)
	if limit <= 0 || limit > n {
		limit = n
	}
	out := make([]FlowRecord, limit)
	copy(out, f.ring[n-limit:])
	return out
}

func (f *flowInspector) clear() {
	if f == nil {
		return
	}
	f.mu.Lock()
	f.ring = f.ring[:0]
	f.mu.Unlock()
}

func (e *Engine) FlowsJSON(limit int) string {
	raw, err := json.Marshal(e.flows.snapshot(limit))
	if err != nil {
		return "[]"
	}
	return string(raw)
}

func (e *Engine) recordFlow(host string, target targetAddr, transport, action string, groupID int) {
	if e.flows == nil {
		return
	}
	e.flows.record(FlowRecord{
		Host:      host,
		IP:        target.effectiveIP().String(),
		Port:      target.Port,
		Transport: transport,
		Action:    action,
		GroupID:   groupID,
	})
}
