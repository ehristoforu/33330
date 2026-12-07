//go:build !linux

package tunnel

import (
	"errors"
	"os"
)

type LinuxTun struct{ name string }

func OpenTun(name string) (*LinuxTun, error) {
	return nil, errors.New("tun: only Linux is supported on the server")
}
func (t *LinuxTun) File() *os.File { return nil }

func (t *LinuxTun) ReadPacket(b []byte) (int, error)  { return 0, errors.New("tun: unsupported") }
func (t *LinuxTun) WritePacket(b []byte) (int, error) { return 0, errors.New("tun: unsupported") }
func (t *LinuxTun) Close() error                      { return nil }
func (t *LinuxTun) Name() string                      { return t.name }
