package wgmode

import (
	"fmt"
	"net"
	"os"
	"strings"
	"syscall"
	"time"
)

// ReceiveFD слушает unix-сокет и получает один TUN-fd через SCM_RIGHTS.
//
// Как в qWDTT (go_client/tun_fd.go): Go-ядро — сервер, Android — клиент.
// Раньше было наоборот — Android слушал, ядро дозванивалось, и первая попытка
// почти всегда получала connection refused (гонка с establish()).
func ReceiveFD(sockPath string, timeout time.Duration) (*os.File, error) {
	name := sockPath
	if !strings.HasPrefix(name, "@") {
		name = "@" + name
	}
	addr := &net.UnixAddr{Name: name, Net: "unix"}
	ln, err := net.ListenUnix("unix", addr)
	if err != nil {
		return nil, fmt.Errorf("wgmode: tun sock listen: %w", err)
	}
	defer ln.Close()
	_ = ln.SetDeadline(time.Now().Add(timeout))
	uc, err := ln.AcceptUnix()
	if err != nil {
		return nil, fmt.Errorf("wgmode: tun sock accept: %w", err)
	}
	defer uc.Close()
	_ = uc.SetReadDeadline(time.Now().Add(10 * time.Second))
	buf := make([]byte, 4)
	oob := make([]byte, 512)
	_, oobn, _, _, err := uc.ReadMsgUnix(buf, oob)
	if err != nil {
		return nil, fmt.Errorf("wgmode: fd read: %w", err)
	}
	scms, err := syscall.ParseSocketControlMessage(oob[:oobn])
	if err != nil || len(scms) == 0 {
		return nil, fmt.Errorf("wgmode: no control message")
	}
	fds, err := syscall.ParseUnixRights(&scms[0])
	if err != nil || len(fds) == 0 {
		return nil, fmt.Errorf("wgmode: no fd received")
	}
	return os.NewFile(uintptr(fds[0]), "tun"), nil
}
