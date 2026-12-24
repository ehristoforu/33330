package baseengine

import "testing"

func TestFlowInspectorRing(t *testing.T) {
	e := &Engine{cfg: defaultConfig(), stats: newStats(defaultConfig(), Version), flows: newFlowInspector()}
	for i := 0; i < 70; i++ {
		e.flows.record(FlowRecord{Host: "example.com", Port: 443, Action: "dpi", GroupID: i})
	}
	got := e.flows.snapshot(5)
	if len(got) != 5 {
		t.Fatalf("snapshot len = %d", len(got))
	}
	if got[4].GroupID != 69 || got[0].GroupID != 65 {
		t.Fatalf("ring order = %+v", got)
	}
	if len(e.flows.snapshot(0)) != flowInspectorCap {
		t.Fatalf("ring cap = %d", len(e.flows.snapshot(0)))
	}
	raw := e.FlowsJSON(2)
	if raw == "[]" || raw == "" {
		t.Fatalf("json = %q", raw)
	}
	e.flows.clear()
	if len(e.flows.snapshot(0)) != 0 {
		t.Fatal("clear failed")
	}
}
