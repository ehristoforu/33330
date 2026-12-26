package awgmode

import (
	"fmt"
	"net"
	"os"
	"syscall"
)

func protectSocket(fd int) {
	if fd < 0 {
		return
	}
	name := fmt.Sprintf("@framecraft_protect_%d", os.Getuid())
	conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: name, Net: "unix"})
	if err != nil {
		return
	}
	defer conn.Close()
	rights := syscall.UnixRights(fd)
	_, _, _ = conn.WriteMsgUnix([]byte{1}, rights, nil)
}
