package baseengine

import (
	"sync"
	"time"
)

const preferredGroupTTL = 600 * time.Second

type preferredTracker struct {
	mu            sync.Mutex
	promoted      int
	promotedUntil time.Time
	streakID      int
	streakCount   int
	now           func() time.Time
}

func newPreferredTracker() *preferredTracker {
	return &preferredTracker{promoted: -1, streakID: -1, now: time.Now}
}

func (p *preferredTracker) timeNow() time.Time {
	if p.now != nil {
		return p.now()
	}
	return time.Now()
}

func (p *preferredTracker) lookup() (int, bool) {
	if p == nil {
		return -1, false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.promoted >= 0 && p.timeNow().Before(p.promotedUntil) {
		return p.promoted, true
	}
	if p.promoted >= 0 {
		p.promoted = -1
	}
	return -1, false
}

func (p *preferredTracker) recordWin(groupID int) (promoted bool, changed bool) {
	if p == nil || groupID <= 0 {
		return false, false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if groupID == p.streakID {
		p.streakCount++
	} else {
		p.streakID = groupID
		p.streakCount = 1
	}
	if p.streakCount < 2 {
		return false, false
	}
	changed = p.promoted != groupID
	p.promoted = groupID
	p.promotedUntil = p.timeNow().Add(preferredGroupTTL)
	return true, changed
}

func (p *preferredTracker) demote(groupID int) bool {
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.promoted != groupID {
		return false
	}
	p.promoted = -1
	p.streakID = -1
	p.streakCount = 0
	return true
}

func (p *preferredTracker) reset() {
	if p == nil {
		return
	}
	p.mu.Lock()
	p.promoted = -1
	p.promotedUntil = time.Time{}
	p.streakID = -1
	p.streakCount = 0
	p.mu.Unlock()
}

func (e *Engine) preferredGroup() int {
	if e == nil || e.preferred == nil || !e.cfg.HostCache {
		return -1
	}
	if id, ok := e.preferred.lookup(); ok {
		return id
	}
	return -1
}

func (e *Engine) recordGroupWin(groupID int) {
	if e == nil || e.preferred == nil || !e.cfg.HostCache {
		return
	}
	if promoted, changed := e.preferred.recordWin(groupID); promoted && changed {
		e.logLimited("promote", "Маршрут: группа #%d закреплена как основная", groupID)
	}
}

func (e *Engine) demoteGroup(groupID int) {
	if e == nil || e.preferred == nil || !e.cfg.HostCache {
		return
	}
	if e.preferred.demote(groupID) {
		e.logLimited("demote", "Маршрут: группа #%d снята с закрепления", groupID)
	}
}
