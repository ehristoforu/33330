package baseengine

import (
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"strings"
	"syscall"
	"time"
)

func ReceiveTUNFD(ctx context.Context, sockPath string, timeout time.Duration) (*os.File, error) {
	name := sockPath
	if !strings.HasPrefix(name, "@") {
		name = "@" + name
	}
	addr := &net.UnixAddr{Name: name, Net: "unix"}
	ln, err := net.ListenUnix("unix", addr)
	if err != nil {
		return nil, fmt.Errorf("base: tun sock listen: %w", err)
	}
	defer ln.Close()
	deadline := time.Now().Add(timeout)
	var uc *net.UnixConn
	for {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		left := time.Until(deadline)
		if left <= 0 {
			return nil, errors.New("base: tun fd timeout")
		}
		if left > 500*time.Millisecond {
			left = 500 * time.Millisecond
		}
		_ = ln.SetDeadline(time.Now().Add(left))
		uc, err = ln.AcceptUnix()
		if err == nil {
			break
		}
		var ne net.Error
		if !errors.As(err, &ne) || !ne.Timeout() {
			return nil, fmt.Errorf("base: tun sock accept: %w", err)
		}
	}
	defer uc.Close()
	_ = uc.SetReadDeadline(time.Now().Add(10 * time.Second))
	buf := make([]byte, 4)
	oob := make([]byte, 512)
	_, oobn, _, _, err := uc.ReadMsgUnix(buf, oob)
	if err != nil {
		return nil, fmt.Errorf("base: tun fd read: %w", err)
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:oobn])
	if err != nil || len(msgs) == 0 {
		return nil, errors.New("base: tun fd control message missing")
	}
	fds, err := syscall.ParseUnixRights(&msgs[0])
	if err != nil || len(fds) == 0 {
		return nil, errors.New("base: tun fd not received")
	}
	syscall.CloseOnExec(fds[0])
	return os.NewFile(uintptr(fds[0]), "tun"), nil
}
