package lanternbridge

import (
	"encoding/json"
	"errors"
	"fmt"
	"strings"

	lbA "github.com/getlantern/lantern-box/adapter"
	"github.com/getlantern/radiance/common/settings"
	"github.com/getlantern/radiance/vpn"
)

// ---- Server selection & probe surface for the app's Lantern settings ----

// lanternServer is one selectable Lantern server as the app's settings screen
// sees it. The server list itself comes from Radiance's config handler and is
// refreshed by Lantern's own background config updates — nothing here pins it.
type lanternServer struct {
	Tag     string `json:"tag"`
	Type    string `json:"type"`
	City    string `json:"city"`
	Country string `json:"country"`
	// CountryCode is the ISO 3166-1 alpha-2 code Lantern itself provides
	// ("US", "DE", ...): the same source the official app renders its flags
	// from. Names alone are unreliable for that ("USA" vs "United States").
	CountryCode string `json:"country_code"`
	// PingMs is the last successful probe latency in milliseconds; Probed
	// distinguishes "measured, fast" from "never answered".
	PingMs uint32 `json:"ping_ms"`
	Probed bool   `json:"probed"`
}

type serversSnapshot struct {
	Status   string          `json:"status"`
	Servers  []lanternServer `json:"servers"`
	Auto     bool            `json:"auto"`
	Selected string          `json:"selected"`
	Current  string          `json:"current"`
}

// ServersJSON lists the current servers with their last probe latency, plus
// the selection state (auto vs pinned) and the currently active server.
func ServersJSON() string {
	b := currentBackend()
	if b == nil {
		return mustJSON(serversSnapshot{Status: string(vpn.Disconnected)})
	}
	snapshot := serversSnapshot{
		Status:  string(b.VPNStatus()),
		Servers: []lanternServer{},
		// AutoConnect is Radiance's own switch between its continuous
		// probe-and-rank auto selection and a user-pinned server.
		Auto: settings.GetBool(settings.AutoConnectKey),
	}
	for _, srv := range b.AllServers() {
		if srv == nil {
			continue
		}
		entry := lanternServer{
			Tag:         srv.Tag,
			Type:        srv.Type,
			City:        srv.Location.City,
			Country:     srv.Location.Country,
			CountryCode: srv.Location.CountryCode,
		}
		if h := srv.SelectionHistory; h != nil && h.LastSuccessDelayMs > 0 {
			entry.PingMs = h.LastSuccessDelayMs
			entry.Probed = true
		}
		snapshot.Servers = append(snapshot.Servers, entry)
	}
	if !snapshot.Auto {
		if sel, exists, err := b.SelectedServer(); err == nil && sel != nil && exists {
			snapshot.Selected = sel.Tag
		}
	}
	if tag, err := b.CurrentAutoSelectedServer(); err == nil {
		snapshot.Current = tag
	}
	return mustJSON(snapshot)
}

// SelectServer switches the live tunnel to the given server tag. The empty
// string restores automatic (fastest) selection. The backend persists the
// choice, so it also survives restarts.
func SelectServer(tag string) error {
	b := currentBackend()
	if b == nil {
		return errors.New("Radiance is not initialized")
	}
	if err := b.SelectServer(tag); err != nil {
		return fmt.Errorf("select Lantern server: %w", err)
	}
	return nil
}

// SwitchPool makes the Server Pool setting a real partition, both ways
// (MSN 3.4.12). The 3.4.11 SR-REJECT pin stopped a worldwide draw from
// entering the manager under "iran", but the reverse move was one-way:
// switching to "global" kept every '-ir-free-' server the manager already
// held (the 3.4.11 field report picked Global and the picker still showed
// the same four Iran servers), and switching back kept any worldwide
// servers already stored. The manager and tunnel therefore still carried
// BOTH pools and the button stayed cosmetic mid-session.
// SwitchPool evicts the other pool's Lantern servers from the manager (and
// the running tunnel, via RemoveServers) so the next draw of the selected
// pool is the only thing the picker and auto group can hold: helpers and
// user-added servers are never pool-tagged and always stay.
// The new pool's RADIANCE_POOL env is applied by the caller at sidecar
// boot; this call only clears what the new pool must not show.
func SwitchPool(pool string) error {
	b := currentBackend()
	if b == nil {
		return errors.New("Radiance is not initialized")
	}
	var mismatch func(tag string) bool
	switch pool {
	case "iran", "ir":
		mismatch = func(tag string) bool { return !strings.Contains(tag, "-ir-free-") }
	default: // "global" and anything unknown: the worldwide sample
		mismatch = func(tag string) bool { return strings.Contains(tag, "-ir-free-") }
	}
	var toEvict []string
	for _, srv := range b.AllServers() {
		if srv == nil || !srv.IsLantern {
			continue
		}
		if lbA.IsHelperTag(srv.Tag) || lbA.IsReverseHelperTag(srv.Tag) {
			continue // pairings are the user's own, never pool members
		}
		if mismatch(srv.Tag) {
			toEvict = append(toEvict, srv.Tag)
		}
	}
	if len(toEvict) == 0 {
		return nil
	}
	if err := b.RemoveServers(toEvict); err != nil {
		return fmt.Errorf("switch Lantern pool: %w", err)
	}
	return nil
}

// PingServers refreshes every server's latency by running Radiance's offline
// URL tests. The fresh results also re-seed the auto-selection ranking.
func PingServers() error {
	b := currentBackend()
	if b == nil {
		return errors.New("Radiance is not initialized")
	}
	if err := b.RunOfflineURLTests(); err != nil {
		return fmt.Errorf("probe Lantern servers: %w", err)
	}
	return nil
}

func mustJSON(value any) string {
	encoded, err := json.Marshal(value)
	if err != nil {
		return "{}"
	}
	return string(encoded)
}
