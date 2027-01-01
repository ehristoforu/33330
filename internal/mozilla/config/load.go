package config

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/routing"
	"github.com/framecraft/framecraft/internal/mozilla/securefile"
)

// Load reads path, filling fields the file omits with defaults. A missing
// file is created with defaults and reported through created. Unknown
// fields are rejected so that typos in a hand-edited file surface.
// Warn receives notices about the config file (dropped settings); the
// program routes it to its log.
var Warn func(string)

// recoverCorrupt handles a config.json that is not JSON at all (empty or
// cut short by a crash, or edited into invalid JSON): the file is kept
// as config.json.corrupt for the user, and the program starts with the
// default settings rather than not at all, which on a phone would leave no
// way to fix it. The accounts are kept apart and come back on their own.
func recoverCorrupt(path string, data []byte, parseErr error) (Config, bool, error) {
	kept := ""
	if len(bytes.TrimSpace(data)) > 0 {
		if err := securefile.WritePrivate(path+".corrupt", data); err != nil {
			return Config{}, false, fmt.Errorf("parsing %s: %w (keeping a copy failed: %v)", path, parseErr, err)
		}
		kept = "; the old file is kept as " + filepath.Base(path) + ".corrupt"
	}
	cfg := Default()
	if err := Save(path, cfg); err != nil {
		return Config{}, false, fmt.Errorf("parsing %s: %w (replacing it failed: %v)", path, parseErr, err)
	}
	if Warn != nil {
		Warn(fmt.Sprintf("%s could not be read (%v); started with the default settings%s", path, parseErr, kept))
	}
	return cfg, true, nil
}

func Load(path string) (cfg Config, created bool, err error) {
	rewrite := false
	data, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		cfg = Default()
		if err := Save(path, cfg); err != nil {
			return Config{}, false, err
		}
		return cfg, true, nil
	}
	if err != nil {
		return Config{}, false, err
	}
	cfg = Default()
	// No Direct list in the file: the region's presets, below.
	cfg.Routing.Direct = nil
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&cfg); err != nil {
		// A setting this build no longer has (or a typo) is dropped with a
		// warning and the file is rewritten without it.
		if !strings.HasPrefix(err.Error(), "json: unknown field") {
			// Not JSON at all (empty or cut short by a crash): start
			// anyway. A wrong value in valid JSON is a person's edit,
			// reported as it is rather than reset.
			if !json.Valid(data) {
				return recoverCorrupt(path, data, err)
			}
			return Config{}, false, fmt.Errorf("parsing %s: %w", path, err)
		}
		cfg = Default()
		cfg.Routing.Direct = nil
		if err := json.Unmarshal(data, &cfg); err != nil {
			return Config{}, false, fmt.Errorf("parsing %s: %w", path, err)
		}
		if Warn != nil {
			Warn(fmt.Sprintf("%s: ignored %s (not a setting of this version); the file is rewritten without it", path, strings.TrimPrefix(err.Error(), "json: ")))
		}
		rewrite = true
	}
	if cfg.Version > CurrentVersion {
		return Config{}, false, fmt.Errorf("%s has config version %d; this build supports up to %d", path, cfg.Version, CurrentVersion)
	}
	// The recommended location is the empty country; "REC" (its server-list
	// code) and "recommended" mean the same.
	if c := strings.TrimSpace(cfg.Proxy.Country); strings.EqualFold(c, "REC") || strings.EqualFold(c, "recommended") {
		cfg.Proxy.Country = ""
		rewrite = true
	}
	if cfg.Proxy.AllowLocked {
		cfg.Proxy.AllowLocked = false
		rewrite = true
	}
	// The WARP list of before the services holds the user's own rules
	// alone: the earlier defaults are the services now.
	if own := slices.DeleteFunc(slices.Clone(cfg.Routing.Warp), func(rule string) bool {
		return slices.Contains(earlierWarpRules, rule)
	}); cfg.Routing.Warp == nil || len(own) != len(cfg.Routing.Warp) {
		cfg.Routing.Warp = append([]string{}, own...)
		rewrite = true
	}
	cfg.Network.UpstreamProxy = CleanUpstreamProxy(cfg.Network.UpstreamProxy)
	if cfg.Accounts.Order == nil {
		cfg.Accounts.Order = []AccountRef{}
	}
	if cfg.DNS.Servers == nil {
		cfg.DNS.Servers = []string{}
	}
	if cfg.Routing.Direct == nil {
		cfg.Routing.Direct = routing.RegionRules(cfg.Routing.Region)
	}
	if cfg.Routing.Block == nil {
		cfg.Routing.Block = []string{}
	}
	cfg.Tun.Programs = CleanTunPrograms(cfg.Tun.Programs)
	// Version 1 added the region's preset rules by itself; they are in
	// the Direct list now, where the user can change them.
	if cfg.Version < 2 {
		cfg.Routing.Direct = routing.WithRegionRules(cfg.Routing.Region, cfg.Routing.Direct)
		rewrite = true
	}
	if err := cfg.Validate(); err != nil {
		return Config{}, false, fmt.Errorf("invalid %s: %w", path, err)
	}
	if rewrite {
		if err := Save(path, cfg); err != nil {
			return Config{}, false, err
		}
	}
	return cfg, false, nil
}

// Save writes cfg to path with owner-only permissions; the file can hold
// the dashboard password hash.
func Save(path string, cfg Config) error {
	cfg.Version = CurrentVersion
	if err := securefile.EnsurePrivateDir(filepath.Dir(path)); err != nil {
		return err
	}
	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	return securefile.WritePrivate(path, append(data, '\n'))
}
