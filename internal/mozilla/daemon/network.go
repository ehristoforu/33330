package daemon

import (
	"context"
	"errors"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/netstate"
	"github.com/framecraft/framecraft/internal/mozilla/proxy"
)

var networkSettleSteps = []time.Duration{0, time.Second, 2 * time.Second, 4 * time.Second, 8 * time.Second}

func (d *Daemon) NetworkChanged(up bool, systemDNS []string) {
	if len(systemDNS) > 0 {
		setSystemDNS(systemDNS)
	}
	netstate.Report(up)
	change := d.networkChanges.Add(1)
	logx.Info("network changed connected=%t", up)
	netstate.SetLabel("")
	if !up {
		return
	}
	proxy.ForgetEdgeFailures()
	e := d.currentEngine()
	if e == nil {
		return
	}
	c := e.currentController()
	if c == nil {
		return
	}
	go d.reconnectOnNewNetwork(e, c, change)
}

func (d *Daemon) reconnectOnNewNetwork(e *engine, c *proxy.Controller, change uint64) {
	c.RetryNow()
	var err error
	for _, wait := range networkSettleSteps {
		select {
		case <-d.stop:
			return
		default:
		}
		if wait > 0 {
			select {
			case <-d.stop:
				return
			case <-time.After(wait):
			}
		}
		if d.networkChanges.Load() != change || d.currentEngine() != e || e.currentController() != c {
			return
		}
		if err = c.Reconnect(); err == nil {
			logx.Info("reconnected to Guardian on the new network")
			return
		}
		if errors.Is(err, proxy.ErrNoUsableSession) {
			break
		}
	}
	logx.Warn("reconnecting to Guardian after a network change failed err=%s", logx.Err(err))
	d.rebuildAfterNetwork(e, c, change)
}

func (d *Daemon) rebuildAfterNetwork(e *engine, old *proxy.Controller, change uint64) {
	if d.networkChanges.Load() != change || d.currentEngine() != e {
		return
	}
	e.mu.Lock()
	if e.controller != old {
		e.mu.Unlock()
		return
	}
	e.controller = nil
	e.mu.Unlock()
	_ = old.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	if err := e.connect(ctx); err != nil {
		logx.Warn("reconnecting to Guardian on the new network failed err=%s", logx.Err(err))
	}
}
