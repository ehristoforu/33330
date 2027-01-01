package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal fun normalizeCottenConfig(cfg: JSONObject) {
    val cotten = cfg.optJSONObject("cotten") ?: JSONObject().also { cfg.put("cotten", it) }
    val preset = cotten.optString("configPreset", "default").trim().lowercase()
    cotten.put("configPreset", if (preset in setOf("default", "speed", "survival", "tcp-survival", "master-storm")) preset else "default")
    fun pick(obj: JSONObject, key: String, allowed: Set<String>, fallback: String) {
        val value = obj.optString(key).trim().lowercase()
        obj.put(key, if (value in allowed) value else fallback)
    }
    pick(cotten, "tunnelMode", setOf("legacy", "cottenmax"), "legacy")
    if (cotten.optString("configPreset") == "master-storm") cotten.put("tunnelMode", "legacy")
    pick(cotten, "transportMode", setOf("preset", "auto", "udp", "tcp", "dot", "doh", "doh3", "doq"), "preset")
    pick(cotten, "deliveryMode", setOf("preset", "txt", "txt-cname", "txt-https", "txt-aaaa", "all"), "preset")
    pick(cotten, "qnameMode", setOf("preset", "off", "moderate", "aggressive"), "preset")
    pick(cotten, "ipMode", setOf("preset", "auto", "dual", "ipv4", "ipv6"), "preset")
    pick(cotten, "queryRateLimit", setOf("off", "2", "3", "5", "8", "10"), "off")
    pick(cotten, "queryRateScope", setOf("total", "resolver", "domain"), "total")
    pick(cotten, "timingMask", setOf("off", "light", "strong"), "off")
    fun clamp(obj: JSONObject, key: String, min: Int, max: Int, fallback: Int) {
        obj.put(key, obj.optInt(key, fallback).coerceIn(min, max))
    }
    clamp(cotten, "backgroundScanParallelism", 1, 100, 1)
    defaults(cotten, "resolverTlsServerName", "")
    defaults(cotten, "resolverTlsPin", "")
    defaults(cotten, "resolverDoTPort", "853")
    defaults(cotten, "resolverDoHPort", "443")
    defaults(cotten, "resolverDoHPath", "/dns-query")
    val max = cotten.optJSONObject("cottenMaxOptions") ?: JSONObject().also { cotten.put("cottenMaxOptions", it) }
    pick(max, "trafficProfile", setOf("full", "low"), "full")
    defaults(max, "lowReductionPercent", 35)
    defaults(max, "standbyDomains", "")
    defaults(max, "failoverAfterMs", 3000)
    defaults(max, "safeQName", 101)
    defaults(max, "maxQName", 253)
    defaults(max, "maxAnswer", 1232)
    defaults(max, "maxPathWindow", 256)
    defaults(max, "maxInflight", 256)
    defaults(max, "fecDownloadEnabled", false)
    defaults(max, "fecDataShards", 4)
    defaults(max, "fecParityShards", 1)
    defaults(max, "sessionIdleMs", 90000)
    defaults(max, "holdMs", 500)
    defaults(max, "discoveryEnabled", false)
    defaults(max, "discoveryCountry", "")
    defaults(max, "discoverySampleRanges", 0)
    defaults(max, "discoveryCacheEnabled", false)
    defaults(max, "discoveryNetworkId", "")
    defaults(max, "discoveryCandidates", "")
    defaults(max, "discoveryWant", 16)
    defaults(max, "discoveryConcurrency", 16)
    defaults(max, "discoveryPaceMs", 20)
    defaults(max, "dnsPaddingBlockSize", 0)
    defaults(max, "labelCountJitter", false)
    defaults(max, "qnameLossGuard", false)
    defaults(max, "doh3FallbackToDoh", false)
    clamp(max, "lowReductionPercent", 10, 90, 35)
    clamp(max, "failoverAfterMs", 100, 60000, 3000)
    clamp(max, "safeQName", 64, 253, 101)
    clamp(max, "maxQName", 64, 253, 253)
    clamp(max, "maxAnswer", 512, 1232, 1232)
    clamp(max, "maxPathWindow", 1, 1024, 256)
    clamp(max, "maxInflight", 1, 4096, 256)
    clamp(max, "fecDataShards", 2, 16, 4)
    clamp(max, "fecParityShards", 1, 4, 1)
    clamp(max, "sessionIdleMs", 1000, 90000, 90000)
    clamp(max, "holdMs", 0, 1500, 500)
    clamp(max, "discoverySampleRanges", 0, 4096, 0)
    clamp(max, "discoveryWant", 1, 4096, 16)
    clamp(max, "discoveryConcurrency", 1, 64, 16)
    clamp(max, "discoveryPaceMs", 1, 60000, 20)
    clamp(max, "dnsPaddingBlockSize", 0, 4096, 0)
    val country = max.optString("discoveryCountry").trim().lowercase()
    max.put("discoveryCountry", if (country.matches(Regex("[a-z]{2}"))) country else "")
    val traffic = max.optString("trafficProfile").trim().lowercase()
    max.put("trafficProfile", if (traffic == "low") "low" else "full")
}
