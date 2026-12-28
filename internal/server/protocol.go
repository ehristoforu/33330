package server

import (
	"strings"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/link"
	"github.com/framecraft/framecraft/internal/obfs"
)

func SupportedProtocols() []string { return link.Protocols() }

func SupportedMethods() []string { return link.Methods() }

func NormalizeProtocol(v string) (string, bool) { return link.NormalizeProtocol(v) }

func NormalizeMethod(v string) (string, bool) { return link.NormalizeMethod(v) }

func ProtocolForSalt(salt string) string {
	switch salt {
	case obfs.SaltWDTT:
		return config.ProtocolQWDTT
	case obfs.SaltMRTT:
		return config.ProtocolMRTT
	case obfs.SaltCSQTT:
		return config.ProtocolCSQTT
	default:
		return config.ProtocolQWDTT
	}
}

func containsFold(list []string, v string) bool {
	for _, x := range list {
		if strings.EqualFold(strings.TrimSpace(x), v) {
			return true
		}
	}
	return false
}

func AccessAllows(a *config.Access, protocol, method string) bool {
	if a == nil {
		return false
	}
	if len(a.Protocols) > 0 && !containsFold(a.Protocols, protocol) {
		return false
	}
	if len(a.Methods) > 0 && !containsFold(a.Methods, method) {
		return false
	}
	return true
}

func (s *Store) PasswordsFor(protocol, method string) []string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]string, 0, len(s.byPass))
	for p, a := range s.byPass {
		if a.Disabled {
			continue
		}
		if AccessAllows(a, protocol, method) {
			out = append(out, p)
		}
	}
	return out
}

func (s *Store) AccessForPassword(password string) *config.Access {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.byPass[password]
}
