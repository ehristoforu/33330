//go:build linux

package tunnel

import (
	"fmt"
	"os"

	"golang.org/x/sys/unix"
)

type LinuxTun struct {
	f    *os.File
	name string
}

func OpenTun(name string) (*LinuxTun, error) {
	fd, err := unix.Open("/dev/net/tun", unix.O_RDWR|unix.O_CLOEXEC, 0)
	if err != nil {
		return nil, fmt.Errorf("open /dev/net/tun: %w", err)
	}
	ifr, err := unix.NewIfreq(name)
	if err != nil {
		unix.Close(fd)
		return nil, err
	}
	ifr.SetUint16(unix.IFF_TUN | unix.IFF_NO_PI)
	if err := unix.IoctlIfreq(fd, unix.TUNSETIFF, ifr); err != nil {
		unix.Close(fd)
		return nil, fmt.Errorf("TUNSETIFF: %w", err)
	}
	return &LinuxTun{f: os.NewFile(uintptr(fd), "/dev/net/tun"), name: name}, nil
}

// File отдаёт fd для userspace WireGuard (DTLS-путь).
func (t *LinuxTun) File() *os.File { return t.f }

func (t *LinuxTun) ReadPacket(b []byte) (int, error)  { return t.f.Read(b) }
func (t *LinuxTun) WritePacket(b []byte) (int, error) { return t.f.Write(b) }
func (t *LinuxTun) Close() error                      { return t.f.Close() }
func (t *LinuxTun) Name() string                      { return t.name }
