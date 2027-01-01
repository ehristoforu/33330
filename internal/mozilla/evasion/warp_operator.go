package evasion

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
)

// NetworkOperator finds the network's AS, a name for it, and its country;
// all empty when nothing answers. The key is the AS ("AS58224"): a new
// Wi-Fi of the same operator starts with what worked on the others.
//
// The country is where Cloudflare places the address, not where it is
// registered: networks in Iran also use addresses leased from abroad, which
// every registry puts in Germany or Azerbaijan. Cloudflare's speed test
// (metaURL) answers all three at once, the AS as the Internet routes the
// address; it answers only a request that comes from its own page, which
// fetchDirect's Referer says. Without it, ipwho.is, which names the ISP
// that serves the address ("Iran Telecommunication Company PJS") rather
// than the AS holder, and Cloudflare's trace for the country. ifconfig.co,
// asked until 2026-12-09, named a third country for the same address at
// the same time, and is no longer asked.
func (builtin) NetworkOperator(ctx context.Context, fetch func(ctx context.Context, url string) ([]byte, error)) (key, name, country string) {
	if key, name, country := cloudflareMeta(ctx, fetch); key != "" {
		return key, name, country
	}
	body, err := fetch(ctx, whoURL)
	if err != nil {
		return "", "", ""
	}
	var m map[string]any
	if json.Unmarshal(body, &m) != nil {
		return "", "", ""
	}
	c, _ := m["connection"].(map[string]any)
	asn := strings.TrimPrefix(fmt.Sprint(c["asn"]), "AS")
	if asn == "" || asn == "<nil>" || asn == "0" {
		return "", "", ""
	}
	key = "AS" + asn
	org := fmt.Sprint(c["isp"])
	if org == "" || org == "<nil>" {
		org = fmt.Sprint(c["org"])
	}
	org = strings.TrimSpace(strings.TrimSuffix(org, "<nil>"))
	country = cloudflareCountry(ctx, fetch)
	if country == "" {
		country = countryCode(fmt.Sprint(m["country_code"]))
	}
	if org == "" {
		return key, key, country
	}
	return key, org + " (" + key + ")", country
}

// metaURL is Cloudflare's speed test's answer about the asking address: its
// AS, the AS's holder, and the country and city Cloudflare places it in.
const metaURL = "https://speed.cloudflare.com/meta"

// cloudflareMeta is the operator from metaURL, empty without an AS.
func cloudflareMeta(ctx context.Context, fetch func(ctx context.Context, url string) ([]byte, error)) (key, name, country string) {
	body, err := fetch(ctx, metaURL)
	if err != nil {
		return "", "", ""
	}
	var m struct {
		ASN     json.Number `json:"asn"`
		Org     string      `json:"asOrganization"`
		Country string      `json:"country"`
	}
	if json.Unmarshal(body, &m) != nil {
		return "", "", ""
	}
	if n, err := m.ASN.Int64(); err != nil || n <= 0 {
		return "", "", ""
	}
	key = "AS" + m.ASN.String()
	if org := strings.TrimSpace(m.Org); org != "" {
		return key, org + " (" + key + ")", countryCode(m.Country)
	}
	return key, key, countryCode(m.Country)
}

// whoURL is ipwho.is's answer about the asking address: its AS and ISP.
const whoURL = "https://ipwho.is/?fields=connection,country_code"

// traceURL is Cloudflare's answer about the asking address, reached by its
// own address, without a name to look up.
const traceURL = "https://1.1.1.1/cdn-cgi/trace"

// cloudflareCountry is the country Cloudflare places the address in (its
// loc), or "" when it does not answer or does not know.
func cloudflareCountry(ctx context.Context, fetch func(ctx context.Context, url string) ([]byte, error)) string {
	body, err := fetch(ctx, traceURL)
	if err != nil {
		return ""
	}
	for _, line := range strings.Split(string(body), "\n") {
		if loc, ok := strings.CutPrefix(strings.TrimSpace(line), "loc="); ok {
			return countryCode(loc)
		}
	}
	return ""
}

// countryCode is s as a country's two capital letters, or "": Cloudflare's
// XX (unknown) and T1 (Tor) are none.
func countryCode(s string) string {
	s = strings.ToUpper(strings.TrimSpace(s))
	if len(s) != 2 || s == "XX" || s == "T1" || s[0] < 'A' || s[0] > 'Z' || s[1] < 'A' || s[1] > 'Z' {
		return ""
	}
	return s
}
