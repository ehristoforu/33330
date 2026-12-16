package server

import (
	"fmt"
	"log"
	"sync"
	"time"
)

type LogEntry struct {
	Time    string `json:"time"`
	Level   string `json:"level"`
	Message string `json:"message"`
}

type LogBuffer struct {
	mu      sync.Mutex
	max     int
	entries []LogEntry
}

func NewLogBuffer(max int) *LogBuffer {
	if max <= 0 {
		max = 300
	}
	return &LogBuffer{max: max}
}

var defaultLogs = NewLogBuffer(500)

func Logs() *LogBuffer { return defaultLogs }

func (b *LogBuffer) Add(level, msg string) {
	e := LogEntry{Time: time.Now().Format(time.RFC3339), Level: level, Message: msg}
	b.mu.Lock()
	b.entries = append(b.entries, e)
	if len(b.entries) > b.max {
		b.entries = b.entries[len(b.entries)-b.max:]
	}
	b.mu.Unlock()
}

func (b *LogBuffer) Recent(limit int, level string) []LogEntry {
	b.mu.Lock()
	defer b.mu.Unlock()
	if limit <= 0 || limit > b.max {
		limit = b.max
	}
	out := make([]LogEntry, 0, min(limit, len(b.entries)))
	for i := len(b.entries) - 1; i >= 0 && len(out) < limit; i-- {
		e := b.entries[i]
		if level != "" && level != "all" && e.Level != level {
			continue
		}
		out = append(out, e)
	}
	for i, j := 0, len(out)-1; i < j; i, j = i+1, j-1 {
		out[i], out[j] = out[j], out[i]
	}
	return out
}

func Logf(level, format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	defaultLogs.Add(level, msg)
	if level == "error" {
		log.Printf("ERROR %s", msg)
		return
	}
	log.Print(msg)
}
