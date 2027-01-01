package config

// Routing sends chosen destinations directly through the local network, or
// refuses them, instead of through Guardian proxy (package routing). Off
// by default.
type Routing struct {
	Enabled bool `json:"enabled"`
	// Region is the country whose sites and networks go directly
	// (routing.Regions: ir, cn, ru, af, tr, id, br, or "" for none). Its
	// preset rules (routing.RegionRules, private networks included) are
	// put in Direct, where the user can change them; another region
	// replaces them with its own.
	Region string `json:"region"`
	// Direct and Block are rules: geosite:TAG, geoip:TAG, ext:FILE:TAG,
	// domain:NAME, full:NAME, keyword:TEXT, regexp:EXPR, an IP, or a CIDR.
	// Block wins. Direct holds the region's presets and the user's rules.
	Direct []string `json:"direct"`
	Block  []string `json:"block"`
	// Proxy are rules for connections that always go through Guardian's
	// proxy; they win over every other list (Block, Direct, and WARP's).
	Proxy []string `json:"proxy"`
	// WarpServices are the services whose connections go through WARP
	// alone, not on to Guardian, while WARP carries the connections
	// (network.warp_enabled): services that work from Iran's address WARP
	// shows, sent the shorter way for speed and to spare the account's
	// quota. Names of WarpServiceRules. Warp adds rules of the user's own.
	// Direct and Block win.
	WarpServices []string `json:"warp_services"`
	Warp         []string `json:"warp"`
	// WarpOtherPorts sends the connections to the ports Mozilla does not
	// connect to (TCP besides 80, 443, 8080, and 8443; UDP outside
	// proxy.UDPPorts: calls, games, mail, SSH) through WARP while it
	// carries the connections; else they do not go out. On by default.
	WarpOtherPorts bool `json:"warp_other_ports"`
	// ResolveDomains looks up names that no domain rule matched to apply
	// the IP rules to them (a DNS query per new name, outside the proxy).
	ResolveDomains bool `json:"resolve_domains"`
	// GeoSiteURL and GeoIPURL are the v2ray lists, downloaded again every
	// UpdateInterval into data/routing.
	GeoSiteURL     string   `json:"geosite_url"`
	GeoIPURL       string   `json:"geoip_url"`
	UpdateInterval Duration `json:"update_interval"`
}

// WarpServiceRules are the rules of each service routing.warp_services
// can name: the geo lists' tags, so they grow with the lists. Instagram's
// pictures and videos come from Meta's CDN, which is not in its tag. None
// of these refuses the Iranian address WARP shows; a service that does
// (Google's paid and AI ones, Spotify) must not be here. A tag the lists
// of routing.geosite_url lack is left out (routing.Router.MissingWarp).
var WarpServiceRules = map[string][]string{
	"telegram":  {"geosite:telegram", "geoip:telegram"},
	"instagram": {"geosite:instagram", "domain:fbcdn.net", "domain:fbsbx.com"},
	"whatsapp":  {"geosite:whatsapp"},
	"youtube":   {"geosite:youtube"},
}

// DefaultWarpServices are routing.warp_services by default: all of them.
var DefaultWarpServices = []string{"telegram", "instagram", "whatsapp", "youtube"}

// WarpRules are the rules of the routing's WARP list: those of the
// services, then the user's own.
func (r Routing) WarpRules() []string {
	var rules []string
	for _, name := range r.WarpServices {
		rules = append(rules, WarpServiceRules[name]...)
	}
	return append(rules, r.Warp...)
}

// earlierWarpRules were routing.warp by default before the services; a
// config that still holds them is cleared of them on load (Load).
var earlierWarpRules = []string{
	// Telegram: its apps, the web, the CDN, Telegraph, and Fragment.
	"domain:telegram.org", "domain:t.me", "domain:telegram.me", "domain:telegram.dog",
	"domain:telesco.pe", "domain:tdesktop.com", "domain:tg.dev", "domain:telegra.ph",
	"domain:graph.org", "domain:cdn-telegram.org", "domain:telegram-cdn.org",
	"domain:fragment.com", "domain:comments.app",
	"91.108.4.0/22", "91.108.8.0/22", "91.108.12.0/22", "91.108.16.0/22",
	"91.108.20.0/22", "91.108.56.0/22", "91.105.192.0/23", "95.161.64.0/20",
	"149.154.160.0/20", "185.76.151.0/24",
	"2001:67c:4e8::/48", "2001:b28:f23c::/48", "2001:b28:f23d::/48", "2001:b28:f23f::/48",
	"2a0a:f280::/32",
	// Instagram, and the Meta CDN its pictures and videos come from.
	"domain:instagram.com", "domain:cdninstagram.com", "domain:ig.me", "domain:instagr.am",
	"domain:fbcdn.net", "domain:fbsbx.com",
	// WhatsApp: its apps, the web, links, and media.
	"domain:whatsapp.net", "domain:whatsapp.com", "domain:wa.me", "domain:whatsapp.biz",
	// YouTube: the site and its short links, the videos, the pictures, the
	// app's API, embedded players, and YouTube Kids.
	"domain:youtube.com", "domain:youtu.be", "domain:yt.be", "domain:googlevideo.com",
	"domain:ytimg.com", "domain:yt3.ggpht.com", "domain:yt4.ggpht.com",
	"domain:youtubei.googleapis.com", "domain:youtube.googleapis.com",
	"domain:youtube-nocookie.com", "domain:youtubekids.com",
}
