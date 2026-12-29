package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

object DirectModeConfigBuilder {
    fun build(
        identity: WarpIdentity,
        custom: ParsedVpnConfig?,
        settings: AppSettings,
        mode: String,
        scannedEndpoints: List<String> = emptyList(),
        scanProfile: ModeSecrets.WarpScanProfile? = null,
    ): JSONObject {
        if (custom != null && mode == BaseModeCatalog.AUTOWARP) {
            val awg = custom.awg
            val endpoints = if (custom.isWarp) {
                val filtered = cloudflareCustomEndpoint(custom.endpoint)
                val extras = scannedEndpoints.map { it.trim() }.filter { WarpEndpoints.valid(it) && it != filtered }
                val pool = BaseModeCatalog.verifiedEndpoints.shuffled()
                (listOfNotNull(filtered) + extras + pool).distinct()
            } else {
                listOf(custom.endpoint)
            }
            return JSONObject()
                .put("endpoint", endpoints.first())
                .put("endpoints", JSONArray(endpoints))
                .put("privateKey", custom.privateKey)
                .put("peerPublicKey", custom.peerPublicKey)
                .put("presharedKey", custom.presharedKey)
                .put("reserved", JSONArray(custom.reserved))
                .put("addressV4", custom.addressV4)
                .put("addressV6", if (settings.warpIpv4Only) "" else custom.addressV6)
                .put("mtu", custom.mtu)
                .put("awg", awgJson(awg))
        }
        val scanned = scannedEndpoints.map { it.trim() }.filter { WarpEndpoints.valid(it) }
        val endpoint = BaseModeCatalog.directEndpointFor(settings, scanned)
        val junk = BaseModeCatalog.junkFor(settings.awgJunkPreset)
        val i1Key = when (settings.awgI1Preset) {
            "auto" -> "compact"
            "off" -> "off"
            else -> settings.awgI1Preset
        }
        val awg = AwgParams(
            jc = junk.jc,
            jmin = junk.jmin,
            jmax = junk.jmax,
            s1 = 0,
            s2 = 0,
            h1 = 1L,
            h2 = 2L,
            h3 = 3L,
            h4 = 4L,
        )
        val endpoints = endpointCandidates(settings, endpoint, scanned)
        val applied = scanProfile?.takeIf { it.isValid() }
        val finalAwg = if (applied != null) {
            awg.copy(
                jc = applied.jc,
                jmin = applied.jmin,
                jmax = applied.jmax,
                i1 = applied.i1,
            )
        } else {
            awg
        }
        return JSONObject()
            .put("endpoint", endpoint)
            .put("endpoints", JSONArray(endpoints))
            .put("privateKey", identity.privateKey)
            .put("peerPublicKey", identity.peerPublicKey)
            .put("presharedKey", "")
            .put("reserved", JSONArray(identity.reserved))
            .put("addressV4", identity.addressV4)
            .put("addressV6", if (settings.warpIpv4Only) "" else identity.addressV6)
            .put("mtu", 1280)
            .put("awgStealth", applied == null)
            .put("i1Preset", if (applied != null) "off" else i1Key)
            .put("awg", awgJson(finalAwg))
    }

    private fun cloudflareCustomEndpoint(raw: String): String? {
        val ep = raw.trim()
        if (ep.isEmpty() || ep.any { it.isWhitespace() }) return null
        if (ep.startsWith("[")) {
            val close = ep.indexOf(']')
            if (close <= 1 || close + 1 >= ep.length || ep[close + 1] != ':') return null
            val host = ep.substring(1, close)
            val port = ep.substring(close + 2).toIntOrNull() ?: return null
            if (!host.contains(':') || port !in 1..65535) return null
            return ep
        }
        val sep = ep.lastIndexOf(':')
        if (sep <= 0 || ep.indexOf(':') != sep) return null
        val host = ep.substring(0, sep).trim()
        val port = ep.substring(sep + 1).toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return "$host:$port"
    }

    private fun endpointCandidates(settings: AppSettings, endpoint: String, scanned: List<String>): List<String> {
        if (settings.warpEndpointPreset == "custom") return listOf(endpoint)
        val extras = scanned.filter { it != endpoint }
        val verified = BaseModeCatalog.verifiedEndpoints.filter { it != endpoint }.shuffled()
        val pool = if (settings.warpEndpointPreset == "auto") {
            (extras + verified).distinct()
        } else {
            (verified + extras).distinct()
        }
        return (listOf(endpoint) + pool).distinct()
    }

    internal fun awgJson(awg: AwgParams): JSONObject = JSONObject()
        .put("jc", awg.jc)
        .put("jmin", awg.jmin)
        .put("jmax", awg.jmax)
        .put("s1", awg.s1)
        .put("s2", awg.s2)
        .put("s3", awg.s3)
        .put("s4", awg.s4)
        .put("h1", awg.h1)
        .put("h2", awg.h2)
        .put("h3", awg.h3)
        .put("h4", awg.h4)
        .put("i1", awg.i1)
        .put("i2", awg.i2)
        .put("i3", awg.i3)
        .put("i4", awg.i4)
        .put("i5", awg.i5)
        .put("contentPaddingAddition", awg.contentPaddingAddition)
        .put("maxHandshakeAttempts", awg.maxHandshakeAttempts)
        .put("keepaliveTimeout", awg.keepaliveTimeout)
        .put("rejectAfterTime", awg.rejectAfterTime)
        .put("rekeyAfterTime", awg.rekeyAfterTime)
        .put("rekeyTimeout", awg.rekeyTimeout)
        .put("randomTrailers", awg.randomTrailers)
        .put("disableCookies", awg.disableCookies)
}
