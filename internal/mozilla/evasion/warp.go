package evasion

import (
	"context"
	"errors"
)

// The WARP engine's tactics: the ways it reaches Cloudflare's gateways,
// what is kept per network operator (the gateways and the way that worked
// there, and whether the network needed WARP at all), the operator's name,
// and the registration ahead of time.

// fragmentAtSNI cuts the first piece of the ClientHello in the middle of
// the server name.
const fragmentAtSNI = "AETHER_MASQUE_H2_FRAGMENT_SNI=1"

// sniNames are the server names the "sni" way may send, in the order they
// are preferred: sites Cloudflare serves itself, so the name fits the
// address it goes to, and ones a filter has reason to let through. The core
// puts the update manifest's list ("warp": {"sni"}) and the name that
// worked on the operator before these, and the engine takes the first one
// a TLS handshake gets through with (warp.chooseSNI). These are for when
// the manifest has never been read. Measured 2026-12-08 against
// 162.159.198.2: on a home line every name of 129 but a few got through; on
// Irancell only OpenAI's, android.chat.openai.com every time, the others
// one or two times in three, and chatgpt.com not at all: a filter judges
// the exact name, so android.chat.openai.com stays first, and openai.com and
// chatgpt.com stand for the rest of OpenAI's. After them, for a network
// that cuts OpenAI's names, three of other kinds whose real tunnels were
// held 30 s without a cut on a home line (2026-12-08 and 12-09; not yet
// measured on Irancell): grok.com, nodejs.org, hubspot.com.
const sniNames = "android.chat.openai.com,openai.com,chatgpt.com,grok.com,nodejs.org,hubspot.com"

// Tunnels are the ways the engine reaches the gateways, lightest first: with
// another server name (sniNames) than the engine's own (www.cloudflare.com),
// which costs nothing (measured on Irancell, 2026-12-02: every name tried,
// chatgpt.com, yahoo.com and the official client's among them, reached a
// tunnel in 2-9 s) and is first since 2026-12-07, when filters began to
// cut MASQUE over HTTP/2 with the engine's name on IPv4 some 20 s into the
// tunnel while chatgpt.com kept working; then as it is, the engine's own
// name; then with the ClientHello cut in the middle
// of the server name and the rest in large pieces, which defeats inspectors
// that read the name from one packet and costs next to nothing (measured:
// the same 28 s to a tunnel as the plain way); then all of it in 8-16 byte
// pieces with a delay after each, against inspectors that reassemble a few
// packets, which makes a scan slow (two minutes to a gateway where the
// others took 30 s). Each applies to the scan, the tunnel, and the calls to
// the WARP API.
func (builtin) Tunnels() []struct {
	Name      string
	Args, Env []string
} {
	return []struct {
		Name      string
		Args, Env []string
	}{
		{Name: "sni", Env: []string{"AETHER_MASQUE_SNI=" + sniNames}},
		{Name: "plain"},
		{Name: "fragment", Args: []string{"--fragment", "--fragment-size", "100-200", "--fragment-delay", "1-3"}, Env: []string{fragmentAtSNI}},
		{Name: "fragment-fine", Args: []string{"--fragment"}, Env: []string{fragmentAtSNI}},
	}
}

// Prepare registers the engine's identity ahead of time, while Mozilla
// works: the engine needs one before its first tunnel, and gets it from
// Cloudflare's WARP API, which a network that blocks Mozilla may block as
// well. The API is called directly first, then through upstream, the
// program's own proxy, which reaches it through Guardian. It returns how it
// got through.
func (builtin) Prepare(ctx context.Context, register func(ctx context.Context, upstream string) error, upstream string) (string, error) {
	err := register(ctx, "")
	if err == nil {
		return "directly", nil
	}
	if ctx.Err() != nil || upstream == "" {
		return "", err
	}
	if err2 := register(ctx, upstream); err2 != nil {
		return "", errors.Join(err, err2)
	}
	return "through Guardian", nil
}
