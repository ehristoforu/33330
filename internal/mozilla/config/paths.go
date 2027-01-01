package config

import (
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"runtime"

	"github.com/framecraft/framecraft/internal/mozilla/securefile"
)

// DataDirName is the folder next to the executable that holds all
// application data (config, accounts, state) when the core runs on its own:
// moving the executable's folder moves the data with it. Not "data": the
// desktop app's build keeps Flutter's own files in a "data" folder beside
// the core.
const DataDirName = "user-data"

// The desktop app (app/lib/core/core_api.dart, CoreLocator.dataDirFor)
// keeps its data in DataDirName beside it on Windows (the installer puts it
// in a folder of the user's own, so that is writable); on macOS and Linux
// in AppFolder in the user's data location, or, with a PortableMarker file
// beside it, in DataDirName beside it. The app keeps its core in CoreFolder
// beside its executable (Windows, Linux) or beside the executable itself
// (inside the macOS bundle). A core started from either place uses the
// app's data folder, so it sees the app's accounts and settings.
const (
	AppFolder      = "Arman VPN"
	PortableMarker = "portable"
	CoreFolder     = "core"
)

// appExecutables are the desktop app's executables: Windows, Linux, and
// macOS (inside Arman VPN.app/Contents/MacOS).
var appExecutables = []string{"arman-vpn.exe", "arman-vpn", "Arman VPN"}

// DefaultDataDir returns the data folder: DataDirName next to the running
// executable (symlinks resolved, so a linked binary still uses its real
// folder), or, beside the desktop app on macOS and Linux, the app's.
func DefaultDataDir() (string, error) {
	dir, err := executableDir()
	if err != nil {
		return "", err
	}
	data := defaultDataDirFor(dir, runtime.GOOS, os.Getenv, fileExists)
	MoveLegacyDataDir(data)
	return data, nil
}

// The app's data folder on macOS and Linux before 1.0.9, when the program
// was called Firefox VPN: beside the new one, by its new name.
var legacyDataFolders = map[string]string{AppFolder: "Firefox VPN Client", linuxDataFolder: "firefox-vpn-client"}

// MoveLegacyDataDir moves the app's data folder of a version before 1.0.9
// to dir, the app's data folder now, when the old one exists and the new
// one does not yet (the app does the same: app/lib/core/core_api.dart).
// Other folders (Windows' and a portable copy's user-data beside the app)
// keep their name.
func MoveLegacyDataDir(dir string) {
	old, ok := legacyDataFolders[filepath.Base(dir)]
	if !ok {
		return
	}
	legacy := filepath.Join(filepath.Dir(dir), old)
	if _, err := os.Lstat(dir); !errors.Is(err, fs.ErrNotExist) {
		return
	}
	if info, err := os.Lstat(legacy); err != nil || !info.IsDir() {
		return
	}
	_ = os.Rename(legacy, dir)
}

// ProgramDir is the program's folder: the desktop app's when this core
// belongs to it, else the running executable's; empty when unknown.
func ProgramDir() string {
	dir, err := executableDir()
	if err != nil {
		return ""
	}
	if app := appDir(dir, fileExists); app != "" {
		return app
	}
	return dir
}

// executableDir is the running executable's folder, symlinks resolved.
func executableDir() (string, error) {
	exe, err := os.Executable()
	if err != nil {
		return "", fmt.Errorf("locating the executable: %w", err)
	}
	if resolved, err := filepath.EvalSymlinks(exe); err == nil {
		exe = resolved
	}
	return filepath.Dir(exe), nil
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}

// appDir is the desktop app's folder when exeDir is that folder or its
// CoreFolder; "" when the core is on its own.
func appDir(exeDir string, exists func(string) bool) string {
	dirs := []string{exeDir}
	if filepath.Base(exeDir) == CoreFolder {
		dirs = append(dirs, filepath.Dir(exeDir))
	}
	for _, dir := range dirs {
		for _, name := range appExecutables {
			if exists(filepath.Join(dir, name)) {
				return dir
			}
		}
	}
	return ""
}

// defaultDataDirFor is DefaultDataDir without the file system and the
// environment, for tests.
func defaultDataDirFor(exeDir, goos string, getenv func(string) string, exists func(string) bool) string {
	app := appDir(exeDir, exists)
	if app == "" {
		return filepath.Join(exeDir, DataDirName)
	}
	if goos == "windows" || exists(filepath.Join(app, PortableMarker)) {
		return filepath.Join(app, DataDirName)
	}
	home := getenv("HOME")
	if home == "" {
		home = getenv("USERPROFILE")
	}
	switch goos {
	case "darwin":
		return filepath.Join(home, "Library", "Application Support", AppFolder)
	default:
		base := getenv("XDG_DATA_HOME")
		if base == "" {
			base = filepath.Join(home, ".local", "share")
		}
		return filepath.Join(base, linuxDataFolder)
	}
}

// linuxDataFolder is the app's data folder on Linux, in XDG_DATA_HOME.
const linuxDataFolder = "arman-vpn"

// CheckWritable verifies that dir can be created and written, so a
// read-only installation folder fails with a clear message at startup.
func CheckWritable(dir string) error {
	if err := securefile.EnsurePrivateDir(dir); err != nil {
		return fmt.Errorf("data folder %s is not writable: %w (move the program to a writable folder or pass -data-dir)", dir, err)
	}
	probe, err := os.CreateTemp(dir, ".write-test-*")
	if err != nil {
		return fmt.Errorf("data folder %s is not writable: %w (move the program to a writable folder or pass -data-dir)", dir, err)
	}
	name := probe.Name()
	_ = probe.Close()
	return os.Remove(name)
}
