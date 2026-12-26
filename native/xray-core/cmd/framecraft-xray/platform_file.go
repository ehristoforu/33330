package main

import (
	"encoding/json"
	"net"
	"os"
	"strconv"
	"strings"
)

type platformDefault struct {
	Name     string   `json:"name"`
	Index    int32    `json:"index"`
	DNS      []string `json:"dns"`
	Gateways []string `json:"gateways"`
	Type     int32    `json:"type"`
	Metered  bool     `json:"metered"`
}

type platformInterface struct {
	Name      string   `json:"name"`
	Index     int32    `json:"index"`
	MTU       int32    `json:"mtu"`
	Addresses []string `json:"addresses"`
	DNS       []string `json:"dns"`
	Gateways  []string `json:"gateways"`
	Type      int32    `json:"type"`
	Flags     int32    `json:"flags"`
	Metered   bool     `json:"metered"`
}

type platformSnapshot struct {
	Default    *platformDefault    `json:"default"`
	Interfaces []platformInterface `json:"interfaces"`
}

func readPlatformSnapshot(path string) (*platformSnapshot, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var snapshot platformSnapshot
	if err := json.Unmarshal(raw, &snapshot); err != nil {
		return nil, err
	}
	return &snapshot, nil
}

func sanitizePrefix(raw string) string {
	addr := strings.TrimSpace(raw)
	if addr == "" {
		return ""
	}
	if idx := strings.IndexByte(addr, '%'); idx >= 0 {
		rest := addr[idx+1:]
		if slash := strings.IndexByte(rest, '/'); slash >= 0 {
			addr = addr[:idx] + rest[slash:]
		} else {
			addr = addr[:idx]
		}
	}
	if !strings.Contains(addr, "/") {
		ip := net.ParseIP(addr)
		if ip == nil {
			return ""
		}
		if ip.To4() != nil {
			addr += "/32"
		} else {
			addr += "/128"
		}
	}
	if _, _, err := net.ParseCIDR(addr); err != nil {
		return ""
	}
	return addr
}

func readTextFile(path string) (string, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	return string(data), nil
}

func parseHex(raw string) (int, error) {
	value, err := strconv.ParseUint(strings.TrimSpace(raw), 16, 32)
	if err != nil {
		return 0, err
	}
	return int(value), nil
}
