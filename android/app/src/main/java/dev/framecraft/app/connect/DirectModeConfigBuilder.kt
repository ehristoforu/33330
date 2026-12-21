package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

object DirectModeConfigBuilder {
    fun build(identity: WarpIdentity, custom: ParsedVpnConfig?, settings: AppSettings, mode: String): JSONObject {
        if (custom != null && mode == BaseModeCatalog.AWG) {
            val awg = custom.awg
            val endpoints = if (custom.isWarp) {
                val filtered = cloudflareCustomEndpoint(custom.endpoint)
                val pool = BaseModeCatalog.verifiedEndpoints.shuffled()
                (listOfNotNull(filtered) + pool).distinct()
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
        val endpoint = BaseModeCatalog.directEndpointFor(settings)
        val awgMode = mode == BaseModeCatalog.AWG
        val junk = if (awgMode) BaseModeCatalog.junkFor(settings.awgJunkPreset) else BaseModeCatalog.junkFor("auto")
        val i1Key = if (awgMode) {
            when (settings.awgI1Preset) {
                "auto" -> "compact"
                "off" -> "off"
                else -> settings.awgI1Preset
            }
        } else {
            "compact"
        }
        val i1 = if (i1Key == "off") "" else BaseModeCatalog.i1For(i1Key)
        val i2 = if (i1Key == "off") "" else BaseModeCatalog.i2For(i1Key)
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
            i1 = i1,
            i2 = i2,
        )
        val endpoints = endpointCandidates(settings, endpoint)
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
            .put("awg", awgJson(awg))
    }

    private fun cloudflareCustomEndpoint(raw: String): String? {
        val ep = raw.trim()
        val host: String
        val port: Int
        if (ep.startsWith("[")) {
            val close = ep.indexOf(']')
            if (close <= 1 || close + 1 >= ep.length || ep[close + 1] != ':') return null
            host = ep.substring(1, close)
            port = ep.substring(close + 2).toIntOrNull() ?: return null
            if (!host.contains(':')) return null
        } else {
            val sep = ep.lastIndexOf(':')
            if (sep <= 0 || ep.indexOf(':') != sep) return null
            host = ep.substring(0, sep)
            port = ep.substring(sep + 1).toIntOrNull() ?: return null
            if (!Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(host)) return null
        }
        if (port !in 1..65535) return null
        if (port == 443 || port == 1701 || port == 2408 || port == 8095 || port == 8443) return null
        if (host.startsWith("162.159.198.")) return null
        return ep
    }

    private fun endpointCandidates(settings: AppSettings, endpoint: String): List<String> {
        if (settings.warpEndpointPreset == "custom") return listOf(endpoint)
        val pool = if (settings.warpEndpointPreset == "auto") {
            BaseModeCatalog.verifiedEndpoints.shuffled()
        } else {
            BaseModeCatalog.verifiedEndpoints.filter { it != endpoint }.shuffled()
        }
        return (listOf(endpoint) + pool.filter { it != endpoint }).distinct()
    }

    private fun awgJson(awg: AwgParams): JSONObject = JSONObject()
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
}
