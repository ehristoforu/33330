//go:build !linux

package server

import "errors"

func SetupNAT(tunName, subnet string) error {
	return errors.New("NAT setup is only supported on Linux")
}

func TeardownNAT(tunName, subnet string) {}
