//go:build !linux

package torvpn

import "os"

func tunIfaceName(*os.File) string { return "" }

func tunRx(string) int64 { return -1 }
