package awgmode

import (
	"fmt"
	"strconv"
	"strings"
)

func (a AwgParams) validateTiming() error {
	for name, value := range map[string]string{
		"content_padding_addition": a.ContentPaddingAddition,
		"max_handshake_attempts":   a.MaxHandshakeAttempts,
		"keepalive_timeout":        a.KeepaliveTimeout,
		"reject_after_time":        a.RejectAfterTime,
		"rekey_after_time":         a.RekeyAfterTime,
		"rekey_timeout":            a.RekeyTimeout,
	} {
		if err := validateUintRange(value); err != nil {
			return fmt.Errorf("awg.%s: %w", name, err)
		}
	}
	return nil
}

func validateUintRange(value string) error {
	trimmed := strings.TrimSpace(value)
	if trimmed == "" {
		return nil
	}
	parts := strings.Split(trimmed, "-")
	if len(parts) < 1 || len(parts) > 2 {
		return fmt.Errorf("range expected")
	}
	lo, err := strconv.ParseUint(parts[0], 10, 32)
	if err != nil {
		return fmt.Errorf("low value: %w", err)
	}
	hi := lo
	if len(parts) == 2 {
		hi, err = strconv.ParseUint(parts[1], 10, 32)
		if err != nil {
			return fmt.Errorf("high value: %w", err)
		}
	}
	if hi < lo {
		return fmt.Errorf("reversed range")
	}
	return nil
}
