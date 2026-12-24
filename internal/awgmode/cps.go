package awgmode

import (
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"strconv"
	"strings"
)

const cpsMaxLength = 1280

func ValidateCPS(spec string) error {
	_, err := ExpandCPS(spec, 1)
	return err
}

func ExpandCPS(spec string, seed uint64) ([]byte, error) {
	spec = strings.TrimSpace(spec)
	if spec == "" {
		return nil, nil
	}
	out := make([]byte, 0, 64)
	state := seed
	pos := 0
	for pos < len(spec) {
		ch := spec[pos]
		if ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' {
			pos++
			continue
		}
		if ch != '<' {
			return nil, fmt.Errorf("unexpected character %q at %d", ch, pos)
		}
		end := strings.IndexByte(spec[pos:], '>')
		if end < 0 {
			return nil, fmt.Errorf("unterminated tag at %d", pos)
		}
		body := strings.TrimSpace(spec[pos+1 : pos+end])
		pos += end + 1
		fields := strings.Fields(body)
		if len(fields) == 0 {
			return nil, fmt.Errorf("empty tag")
		}
		var err error
		out, err = appendCPSTag(out, fields, &state)
		if err != nil {
			return nil, err
		}
		if len(out) > cpsMaxLength {
			return nil, fmt.Errorf("cps too long: %d > %d", len(out), cpsMaxLength)
		}
	}
	return out, nil
}

func appendCPSTag(out []byte, fields []string, state *uint64) ([]byte, error) {
	tag := strings.ToLower(fields[0])
	arg := func() (int, error) {
		if len(fields) < 2 {
			return 0, fmt.Errorf("%s: missing length", tag)
		}
		n, err := strconv.Atoi(fields[1])
		if err != nil || n < 0 || n > cpsMaxLength {
			return 0, fmt.Errorf("%s: bad length %q", tag, fields[1])
		}
		return n, nil
	}
	switch tag {
	case "b":
		return appendCPSLiteral(out, fields[1:])
	case "r":
		n, err := arg()
		if err != nil {
			return nil, err
		}
		for i := 0; i < n; i++ {
			out = append(out, byte(nextSeed(state)))
		}
		return out, nil
	case "rc":
		n, err := arg()
		if err != nil {
			return nil, err
		}
		const alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
		for i := 0; i < n; i++ {
			out = append(out, alphabet[int(nextSeed(state)%uint64(len(alphabet)))])
		}
		return out, nil
	case "rd":
		n, err := arg()
		if err != nil {
			return nil, err
		}
		for i := 0; i < n; i++ {
			out = append(out, byte('0'+nextSeed(state)%10))
		}
		return out, nil
	case "c":
		var buf [4]byte
		binary.BigEndian.PutUint32(buf[:], uint32(nextSeed(state)))
		return append(out, buf[:]...), nil
	case "t":
		var buf [4]byte
		binary.BigEndian.PutUint32(buf[:], uint32(nextSeed(state)))
		return append(out, buf[:]...), nil
	case "z":
		n, err := arg()
		if err != nil {
			return nil, err
		}
		return append(out, make([]byte, n)...), nil
	default:
		return nil, fmt.Errorf("unknown cps tag %q", tag)
	}
}

func appendCPSLiteral(out []byte, tokens []string) ([]byte, error) {
	if len(tokens) == 0 {
		return nil, fmt.Errorf("b: missing bytes")
	}
	for _, tok := range tokens {
		hexTok := strings.HasPrefix(tok, "0x") || strings.HasPrefix(tok, "0X")
		t := strings.TrimPrefix(strings.TrimPrefix(tok, "0x"), "0X")
		if t == "" {
			return nil, fmt.Errorf("b: empty byte")
		}
		if hexTok && len(t) > 2 && len(t)%2 == 0 {
			raw, err := hex.DecodeString(t)
			if err == nil {
				out = append(out, raw...)
				continue
			}
		}
		var n uint64
		var err error
		if hexTok {
			n, err = strconv.ParseUint(t, 16, 16)
		} else {
			n, err = strconv.ParseUint(t, 10, 16)
		}
		if err != nil || n > 0xff {
			return nil, fmt.Errorf("b: bad byte %q", tok)
		}
		out = append(out, byte(n))
	}
	return out, nil
}

func buildCustomDecoys(specs []string, seed uint64) [][]byte {
	var out [][]byte
	for i, spec := range specs {
		if strings.TrimSpace(spec) == "" {
			continue
		}
		pkt, err := ExpandCPS(spec, seed+uint64(i)*0x9E3779B97F4A7C15)
		if err != nil || len(pkt) == 0 {
			continue
		}
		out = append(out, pkt)
	}
	return out
}
