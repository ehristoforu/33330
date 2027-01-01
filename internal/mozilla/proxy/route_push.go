package proxy

import (
	"context"
	"net"
	"sync/atomic"
	"time"

	"github.com/framecraft/framecraft/internal/mozilla/logx"
)

// openPush connects to Google's push server directly: it keeps one long
// connection open for the notifications of every app, which then neither
// waits for nor breaks with the connection to Guardian. When it cannot be
// reached directly within pushDirectTimeout, it and the next ones go
// through Guardian on port 443 for pushThroughMozillaFor. ok is false when
// the connection is to go through Guardian.
func (o *RoutedOpener) openPush(authority, clientKey string) (conn net.Conn, ok bool) {
	if time.Now().UnixNano() < o.pushViaMozillaUntil.Load() {
		return nil, false
	}
	dial := o.dial
	if remoteClient(clientKey) && o.dialRemote != nil {
		dial = o.dialRemote
	}
	ctx, cancel := context.WithTimeout(context.Background(), pushDirectTimeout)
	defer cancel()
	conn, err := dial(ctx, "tcp", authority)
	if err != nil {
		o.pushViaMozillaUntil.Store(time.Now().Add(pushThroughMozillaFor).UnixNano())
		// Once a run is enough: the network does not change its mind
		// every ten minutes.
		logPush := logx.Debug
		if pushViaMozillaLogged.CompareAndSwap(false, true) {
			logPush = logx.Info
		}
		logPush("Google's push server could not be reached directly; notifications go through Guardian for %s at a time target=%s err=%s", pushThroughMozillaFor, logx.Target(authority), logx.Err(err))
		return nil, false
	}
	o.direct.Add(1)
	logx.Debug("Google's push server directly target=%s", logx.Target(authority))
	return countRouted(conn, &o.meter.directUp, &o.meter.directDown, RouteDirect), true
}

// pushViaMozillaLogged is set once the push server's being unreachable was
// logged at Info.
var pushViaMozillaLogged atomic.Bool
