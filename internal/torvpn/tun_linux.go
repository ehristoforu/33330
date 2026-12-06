//go:build linux

package torvpn

import (
	"os"
	"strconv"
	"strings"
	"syscall"
	"unsafe"

	"golang.org/x/sys/unix"
)

// tunIfaceName — имя интерфейса, полученного через VpnService. Пусто, если fd
// не TUN: тогда ядру нечего читать и приложения никуда не попадут.
func tunIfaceName(f *os.File) string {
	var ifr [40]byte
	_, _, errno := syscall.Syscall(unix.SYS_IOCTL, f.Fd(), unix.TUNGETIFF, uintptr(unsafe.Pointer(&ifr[0])))
	if errno != 0 {
		return ""
	}
	return strings.TrimRight(string(ifr[:16]), "\x00")
}

// tunRx читает счётчик пакетов, которые Android отдал в TUN. Растёт — значит
// приложения шлют трафик в туннель, и проблема дальше по пути.
func tunRx(name string) int64 {
	if name == "" {
		return -1
	}
	b, err := os.ReadFile("/sys/class/net/" + name + "/statistics/rx_packets")
	if err != nil {
		return -1
	}
	n, err := strconv.ParseInt(strings.TrimSpace(string(b)), 10, 64)
	if err != nil {
		return -1
	}
	return n
}
