package wgmode

import (
	"fmt"
	"net"
	"os"
	"syscall"
	"time"
)

// ReceiveFD dials a unix socket and receives one passed file descriptor
// (SCM_RIGHTS). The app sends the TUN fd after building the VPN.
func ReceiveFD(sockPath string, timeout time.Duration) (*os.File, error) {
	deadline := time.Now().Add(timeout)
	var last error
	for time.Now().Before(deadline) {
		f, err := receiveFDOnce(sockPath, 2*time.Second)
		if err == nil {
			return f, nil
		}
		last = err
		time.Sleep(500 * time.Millisecond)
	}
	return nil, fmt.Errorf("wgmode: tun sock: %w", last)
}

func receiveFDOnce(sockPath string, timeout time.Duration) (*os.File, error) {
	d := net.Dialer{Timeout: timeout}
	conn, err := d.Dial("Unix", sockPath)
	if err != nil {
		return nil, fmt.Errorf("wgmode: tun sock dial: %w", err)
	}
	defer conn.Close()
	uc, ok := conn.(*net.UnixConn)
	if !ok {
		return nil, fmt.Errorf("wgmode: not a unix conn")
	}
	_ = uc.SetReadDeadline(time.Now().Add(timeout))
	data := make([]byte, 1)
	oob := make([]byte, 512)
	_, _, _, _, err = uc.ReadMsgUnix(data, oob)
	if err != nil {
		return nil, fmt.Errorf("wgmode: fd read: %w", err)
	}
	scms, err := syscall.ParseSocketControlMessage(oob)
	if err != nil || len(scms) == 0 {
		return nil, fmt.Errorf("wgmode: no control message")
	}
	fds, err := syscall.ParseUnixRights(&scms[0])
	if err != nil || len(fds) == 0 {
		return nil, fmt.Errorf("wgmode: no fd received")
	}
	return os.NewFile(uintptr(fds[0]), "tun"), nil
}
