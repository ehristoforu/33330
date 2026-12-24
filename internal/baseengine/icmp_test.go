package baseengine

import (
	"net/netip"
	"testing"
)

func TestBuildICMPPortUnreachableV4(t *testing.T) {
	orig := buildUDPPacket(netip.MustParseAddr("198.18.0.1"), 50000, netip.MustParseAddr("1.1.1.1"), 443, []byte{1, 2, 3})
	reply := buildICMPPortUnreachable(orig)
	if len(reply) < 20+8+28 {
		t.Fatalf("reply len = %d", len(reply))
	}
	if reply[9] != 1 || reply[20] != 3 || reply[21] != 3 {
		t.Fatalf("icmp header = %v %v %v", reply[9], reply[20], reply[21])
	}
	if reply[12] != 1 || reply[16] != 198 || reply[19] != 1 {
		t.Fatalf("addresses not swapped: %v", reply[12:20])
	}
	if icmpChecksum(reply[20:]) != 0 {
		t.Fatal("bad icmp checksum")
	}
	if buildICMPPortUnreachable([]byte{0x45, 0}) != nil {
		t.Fatal("short packet must fail")
	}
}

func TestBuildICMPPortUnreachableV6(t *testing.T) {
	src := netip.MustParseAddr("fc00::1")
	dst := netip.MustParseAddr("2606:4700:4700::1111")
	orig := buildUDPPacket(src, 50000, dst, 443, []byte{9, 8})
	reply := buildICMPPortUnreachable(orig)
	if len(reply) < 40+8+48 {
		t.Fatalf("reply len = %d", len(reply))
	}
	if reply[6] != 58 || reply[40] != 1 || reply[41] != 4 {
		t.Fatalf("icmp6 header = %v %v %v", reply[6], reply[40], reply[41])
	}
	if reply[8] != 0x26 || reply[24] != 0xfc {
		t.Fatalf("v6 addresses not swapped")
	}
	cs := binaryU16(reply[42:44])
	reply[42], reply[43] = 0, 0
	if icmpv6Checksum(reply[8:24], reply[24:40], reply[40:]) != cs {
		t.Fatal("bad icmp6 checksum")
	}
}

func binaryU16(b []byte) uint16 {
	return uint16(b[0])<<8 | uint16(b[1])
}
