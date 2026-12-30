package daemon

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/framecraft/framecraft/internal/mozilla/accounts"
	"github.com/framecraft/framecraft/internal/mozilla/config"
	"github.com/framecraft/framecraft/internal/mozilla/guardian"
	"github.com/framecraft/framecraft/internal/mozilla/logx"
	"github.com/framecraft/framecraft/internal/mozilla/securefile"
)

const (
	statusFileName    = "status.json"
	selectionFileName = "selection.json"
	stateFileName     = "state.json"
	serverListName    = "servers.json"
	guardianRouteName = "guardian-route.json"
)

type Paths struct {
	Dir           string
	Config        string
	Status        string
	Selection     string
	State         string
	ServerList    string
	GuardianRoute string
}

func NewPaths(dir string) (Paths, error) {
	dir = strings.TrimSpace(dir)
	if dir == "" {
		return Paths{}, fmt.Errorf("data directory is required")
	}
	abs, err := filepath.Abs(dir)
	if err != nil {
		return Paths{}, err
	}
	if err := securefile.EnsurePrivateDir(abs); err != nil {
		return Paths{}, err
	}
	return Paths{
		Dir:           abs,
		Config:        filepath.Join(abs, config.FileName),
		Status:        filepath.Join(abs, statusFileName),
		Selection:     filepath.Join(abs, selectionFileName),
		State:         filepath.Join(abs, stateFileName),
		ServerList:    filepath.Join(abs, serverListName),
		GuardianRoute: filepath.Join(abs, guardianRouteName),
	}, nil
}

func loadConfig(paths Paths) (config.Config, error) {
	config.Warn = func(message string) { logx.Warn("%s", message) }
	accounts.Warn = func(message string) { logx.Warn("%s", message) }
	cfg, created, err := config.Load(paths.Config)
	if err != nil {
		return config.Config{}, err
	}
	if created {
		logx.Info("created default config path=%s", paths.Config)
	}
	cfg.Dashboard.Enabled = false
	logx.Verbose.Store(cfg.Logging.Verbose)
	if err := applyNetwork(cfg); err != nil {
		return config.Config{}, err
	}
	guardian.LoadTokenRouteCache(paths.GuardianRoute)
	return cfg, nil
}

func saveConfig(paths Paths, cfg config.Config) error {
	return config.Save(paths.Config, cfg)
}

func reconcileAccountOrder(cfg *config.Config, list []accounts.Account) (enabled []string, changed bool) {
	stored := make(map[string]bool, len(list))
	for _, acc := range list {
		stored[acc.ID] = true
	}
	order := make([]config.AccountRef, 0, len(list))
	listed := make(map[string]bool, len(cfg.Accounts.Order))
	for _, ref := range cfg.Accounts.Order {
		if !stored[ref.ID] {
			changed = true
			continue
		}
		listed[ref.ID] = true
		order = append(order, ref)
	}
	for _, acc := range list {
		if !listed[acc.ID] {
			order = append(order, config.AccountRef{ID: acc.ID, Enabled: true})
			changed = true
		}
	}
	cfg.Accounts.Order = order
	for _, ref := range order {
		if ref.Enabled {
			enabled = append(enabled, ref.ID)
		}
	}
	return enabled, changed
}

func removeFile(path string) error {
	if err := os.Remove(path); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}
