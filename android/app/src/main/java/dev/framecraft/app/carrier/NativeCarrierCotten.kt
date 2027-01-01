package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun cottenNativeOptions(cotten: JSONObject, domain: String, speedMode: String = "balanced"): JSONObject {
    val o = JSONObject()
    o.put("TERMINAL_UI", "plain")
    o.put("STARTUP_MODE", "resolvers")
    o.put("MIN_UPLOAD_MTU", 40)
    o.put("MIN_DOWNLOAD_MTU", 300)
    o.put("MAX_UPLOAD_MTU", 140)
    o.put("MAX_DOWNLOAD_MTU", 3000)
    o.put("MTU_TEST_RETRIES_RESOLVERS", 3)
    o.put("MTU_TEST_TIMEOUT_RESOLVERS", 2.5)
    o.put("MTU_TEST_PARALLELISM_RESOLVERS", 100)
    o.put("MTU_TEST_RETRIES_LOGS", 5)
    o.put("MTU_TEST_TIMEOUT_LOGS", 2.5)
    o.put("MTU_TEST_PARALLELISM_LOGS", 32)
    o.put("RESOLVER_RATE_LIMIT_ENABLED", true)
    o.put("DNS_RANDOMIZE_QUERY_ID", true)
    o.put("DNS_QNAME_CASE_RANDOMIZATION", false)
    o.put("RESOLVER_IGNORE_INJECTED_NXDOMAIN", true)
    o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", 64)
    o.put("STREAM_QUEUE_INITIAL_CAPACITY", 128)
    o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", 32)
    o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", 256)
    o.put("SOCKS_UDP_ASSOCIATE_READ_TIMEOUT_SECONDS", 30.0)
    val presets = listOf("default", "speed", "survival", "tcp-survival", "master-storm")
    val preset = pickOption(cotten, "configPreset", presets, "default")
    val legacy = preset == "master-storm"
    val survival = preset == "survival"
    val transportMode = pickOption(
        cotten, "transportMode",
        listOf("auto", "udp", "tcp", "dot", "doh", "doh3", "doq"), "preset",
    )
    val deliveryMode = pickOption(
        cotten, "deliveryMode",
        listOf("txt", "txt-cname", "txt-https", "txt-aaaa", "all"), "preset",
    )
    val qnameMode = pickOption(cotten, "qnameMode", listOf("off", "moderate", "aggressive"), "preset")
    val ipMode = pickOption(cotten, "ipMode", listOf("auto", "dual", "ipv4", "ipv6", "preset"), "preset")
    val max = !legacy && cotten.optString("tunnelMode").trim().lowercase() == "cottenmax"
    o.put("CONFIG_PRESET", if (legacy) "default" else preset)
    o.put("LEGACY_SESSION_ID", legacy)
    if (!legacy) o.put("TUNNEL_MODE", if (max) "cottenmax" else "legacy")
    o.put("RESOLVER_IP_MODE", if (legacy || ipMode == "preset") "auto" else ipMode)
    val rate = cotten.optString("queryRateLimit").trim().toIntOrNull()?.takeIf { it in 1..10 } ?: 0
    val scope = pickOption(cotten, "queryRateScope", listOf("total", "resolver", "domain"), "total")
    o.put("QUERY_RATE_LIMIT_PER_SECOND", if (scope == "total") rate else 0)
    o.put("QUERY_RATE_LIMIT_PER_RESOLVER_PER_SECOND", if (scope == "resolver") rate else 0)
    o.put("QUERY_RATE_LIMIT_PER_DOMAIN_PER_SECOND", if (scope == "domain") rate else 0)
    o.put("QUERY_TIMING_JITTER", when (cotten.optString("timingMask").trim()) {
        "light" -> 0.3
        "strong" -> 0.6
        else -> 0.0
    })
    val transport = when {
        legacy -> "udp"
        transportMode != "preset" -> transportMode
        preset == "tcp-survival" -> "tcp"
        else -> "auto"
    }
    o.put("RESOLVER_TRANSPORT", transport)
    if (transport in listOf("dot", "doh", "doh3", "doq")) {
        cotten.optString("resolverTlsServerName").trim().takeIf { it.isNotBlank() }?.let {
            o.put("RESOLVER_TLS_SERVER_NAME", it)
        }
        cotten.optString("resolverTlsPin").trim().takeIf { it.isNotBlank() }?.let {
            o.put("RESOLVER_TLS_PIN", it)
        }
        fun port(key: String, fallback: Int): Int =
            variantInt(cotten, key, 0).takeIf { it in 1..65535 } ?: fallback
        when (transport) {
            "doq" -> o.put("RESOLVER_DOQ_PORT", port("resolverDoTPort", 853))
            "dot" -> o.put("RESOLVER_DOT_PORT", port("resolverDoTPort", 853))
            else -> {
                o.put("RESOLVER_DOH_PORT", port("resolverDoHPort", 443))
                o.put("RESOLVER_DOH_PATH", cotten.optString("resolverDoHPath").trim().ifEmpty { "/dns-query" })
            }
        }
    }
    val queryTypes = when {
        legacy -> listOf("TXT")
        deliveryMode == "txt-cname" -> listOf("TXT", "CNAME")
        deliveryMode == "txt-https" -> listOf("TXT", "HTTPS")
        deliveryMode == "txt-aaaa" -> listOf("TXT", "AAAA")
        deliveryMode == "all" -> listOf("TXT", "CNAME", "NULL", "HTTPS", "AAAA")
        deliveryMode != "preset" -> listOf("TXT")
        preset == "speed" || preset == "tcp-survival" -> listOf("TXT", "HTTPS")
        survival -> listOf("TXT", "CNAME", "HTTPS", "A")
        else -> listOf("TXT")
    }
    o.put("QUERY_TYPES", JSONArray(queryTypes))
    val labels = when {
        legacy || qnameMode == "off" -> 63
        qnameMode == "moderate" -> 42
        qnameMode == "aggressive" -> 32
        survival -> 42
        else -> 63
    }
    o.put("QNAME_LABEL_LENGTH", labels)
    o.put("FAST_CONNECT", true)
    o.put("MTU_BACKGROUND_PARALLELISM", variantInt(cotten, "backgroundScanParallelism", 1).coerceIn(1, 100))
    o.put("ADAPTIVE_DUPLICATION", !legacy)
    o.put("DUPLICATION_PREFER_DISTINCT_DOMAINS", !legacy)
    o.put("DNS_EDNS_COOKIE", !legacy)
    o.put("MTU_ADAPTIVE_GROUPING", !legacy)
    o.put("MTU_PROBE_SAMPLES", if (survival) 5 else 1)
    o.put("MTU_MAX_LOSS", if (survival) 0.5 else 0.0)
    if (!legacy) {
        o.put("ADAPTIVE_DUPLICATION_TARGET_DELIVERY", if (survival) 0.97 else 0.95)
        o.put("EDNS_UDP_SIZE", if (survival) 1232 else 4096)
        o.put("MTU_GROUP_GAP_RATIO", 0.25)
    }
    val m = cotten.optJSONObject("cottenMaxOptions") ?: JSONObject()
    if (!legacy && transport in listOf("dot", "doh", "doh3", "doq") && variantInt(m, "dnsPaddingBlockSize", 0) > 0) {
        o.put("DNS_PADDING_BLOCK_SIZE", variantInt(m, "dnsPaddingBlockSize", 0).coerceIn(16, 4096))
    }
    if (!legacy && transport == "doh3" && looseBool(m, "doh3FallbackToDoh")) {
        o.put("RESOLVER_HTTP3_FALLBACK", true)
    }
    if (max) {
        fun maxNum(key: String, fallback: Int): Int = if (m.has(key)) variantInt(m, key, fallback) else fallback
        val primary = domain.split(',').map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotEmpty() }.distinct()
        val standby = m.optString("standbyDomains").split(',', '\n', ' ')
            .map { it.trim().trimEnd('.').lowercase() }
            .filter { it.isNotEmpty() && it !in primary }.distinct().take((8 - primary.size).coerceAtLeast(0))
        if (standby.isNotEmpty()) o.put("STANDBY_DOMAINS", JSONArray(standby))
        o.put(
            "COTTENMAX_TRAFFIC_PROFILE",
            if (m.optString("trafficProfile").trim().equals("low", ignoreCase = true)) "low" else "full",
        )
        o.put("COTTENMAX_LOW_REDUCTION_PERCENT", maxNum("lowReductionPercent", 35).coerceIn(10, 90))
        o.put("COTTENMAX_FAILOVER_AFTER_MILLISECONDS", maxNum("failoverAfterMs", 3000).coerceIn(100, 60000))
        val hello = (primary + standby).maxOfOrNull {
            "cottenmax-v1.$it".length + 1 + 55 + 54 / labels + (if (looseBool(m, "labelCountJitter")) 3 else 0)
        } ?: 101
        val safe = maxOf(maxNum("safeQName", 101).coerceIn(64, 253), hello).coerceAtMost(253)
        o.put("COTTENMAX_SAFE_QNAME", safe)
        o.put("COTTENMAX_MAX_QNAME", maxOf(maxNum("maxQName", 253).coerceIn(64, 253), safe))
        o.put("COTTENMAX_MAX_ANSWER", maxNum("maxAnswer", 1232).coerceIn(512, 1232))
        o.put("COTTENMAX_MAX_PATH_WINDOW", maxNum("maxPathWindow", 256).coerceIn(1, 1024))
        o.put("COTTENMAX_MAX_INFLIGHT", maxNum("maxInflight", 256).coerceIn(1, 4096))
        o.put("COTTENMAX_FEC_DOWNLOAD_ENABLED", looseBool(m, "fecDownloadEnabled"))
        o.put("COTTENMAX_FEC_DATA_SHARDS", maxNum("fecDataShards", 4).coerceIn(2, 16))
        o.put("COTTENMAX_FEC_PARITY_SHARDS", maxNum("fecParityShards", 1).coerceIn(1, 4))
        o.put("COTTENMAX_SESSION_IDLE_MILLISECONDS", maxNum("sessionIdleMs", 90000).coerceIn(1000, 90000))
        o.put("COTTENMAX_HOLD_MILLISECONDS", maxNum("holdMs", 500).coerceIn(0, 1500))
        o.put("QNAME_LABEL_COUNT_JITTER", looseBool(m, "labelCountJitter"))
        if (looseBool(m, "qnameLossGuard")) o.put("COTTENMAX_QNAME_LOSS_GUARD", true)
        o.put("RESOLVER_DISCOVERY_ENABLED", looseBool(m, "discoveryEnabled"))
        if (looseBool(m, "discoveryEnabled")) {
            o.put("RESOLVER_DISCOVERY_COUNTRY", m.optString("discoveryCountry").trim().lowercase().takeIf { it.matches(Regex("[a-z]{2}")) }.orEmpty())
            o.put("RESOLVER_DISCOVERY_SAMPLE_RANGES", maxNum("discoverySampleRanges", 0).coerceIn(0, 4096))
            o.put("RESOLVER_DISCOVERY_WANT", maxNum("discoveryWant", 16).coerceIn(1, 4096))
            o.put("RESOLVER_DISCOVERY_CONCURRENCY", maxNum("discoveryConcurrency", 16).coerceIn(1, 64))
            o.put("RESOLVER_DISCOVERY_PACE_MILLISECONDS", maxNum("discoveryPaceMs", 20).coerceIn(1, 60000))
            val candidates = m.optString("discoveryCandidates").split(',', '\n', ' ')
                .map { it.trim() }.filter { it.isNotEmpty() }
            if (candidates.isNotEmpty()) o.put("RESOLVER_DISCOVERY_CANDIDATES", JSONArray(candidates))
            if (looseBool(m, "discoveryCacheEnabled")) {
                o.put("RESOLVER_DISCOVERY_CACHE_FILE", "cottendns-discovery-cache.json")
                o.put("RESOLVER_DISCOVERY_NETWORK_ID", m.optString("discoveryNetworkId").take(256).ifBlank { "framecraft" })
            }
        }
    }
    applyCottenSpeed(o, m, max, legacy, speedMode)
    return o
}

private fun applyCottenSpeed(o: JSONObject, m: JSONObject, max: Boolean, legacy: Boolean, speedMode: String) {
    val speed = normalizeSpeedMode(speedMode)
    if (speed == "balanced") return
    val turbo = speed == "turbo"
    if (!legacy) {
        o.put("CONFIG_PRESET", "speed")
        o.put("TUNNEL_MODE", "cottenmax")
        o.put("RESOLVER_TRANSPORT", "auto")
        o.put("QUERY_TYPES", JSONArray(listOf("TXT", "HTTPS")))
        o.put("QNAME_LABEL_LENGTH", 63)
        o.put("ADAPTIVE_DUPLICATION", true)
        o.put("ADAPTIVE_DUPLICATION_TARGET_DELIVERY", 0.95)
        o.put("DNS_EDNS_COOKIE", true)
        o.put("EDNS_UDP_SIZE", 4096)
        o.put("MTU_PROBE_SAMPLES", maxOf(o.optInt("MTU_PROBE_SAMPLES", 1), 4))
        o.put("MTU_MAX_LOSS", maxOf(o.optDouble("MTU_MAX_LOSS", 0.0), 0.25))
        o.put("MAX_UPLOAD_MTU", maxOf(o.optInt("MAX_UPLOAD_MTU", 140), if (turbo) 200 else 180))
        o.put("MAX_DOWNLOAD_MTU", maxOf(o.optInt("MAX_DOWNLOAD_MTU", 3000), 4000))
        o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", if (turbo) 4096 else 2048)
        o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", if (turbo) 1024 else 512)
        o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
        o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", if (turbo) 512 else 256)
        o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
        o.put("ARQ_WINDOW_SIZE", if (turbo) 4096 else 2048)
        o.put("ARQ_INITIAL_RTO_SECONDS", 0.45)
        o.put("ARQ_MAX_RTO_SECONDS", 2.5)
        o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
        o.put("TUNNEL_PROCESS_WORKERS", if (turbo) 16 else 8)
        o.put("TX_CHANNEL_SIZE", if (turbo) 65536 else 32768)
        o.put("RX_CHANNEL_SIZE", if (turbo) 65536 else 32768)
        o.put("COTTENMAX_TRAFFIC_PROFILE", "full")
        o.put("COTTENMAX_MAX_ANSWER", 1232)
        o.put("COTTENMAX_MAX_PATH_WINDOW", maxOf(o.optInt("COTTENMAX_MAX_PATH_WINDOW", 256), if (turbo) 512 else 256))
        o.put("COTTENMAX_MAX_INFLIGHT", maxOf(o.optInt("COTTENMAX_MAX_INFLIGHT", 256), if (turbo) 1024 else 512))
        o.put("COTTENMAX_HOLD_MILLISECONDS", minOf(o.optInt("COTTENMAX_HOLD_MILLISECONDS", 500), if (turbo) 100 else 150))
        o.put("COTTENMAX_SESSION_IDLE_MILLISECONDS", 90000)
        o.put("COTTENMAX_MAX_QNAME", maxOf(o.optInt("COTTENMAX_MAX_QNAME", 253), 253))
        o.put("QNAME_LABEL_COUNT_JITTER", true)
        o.put("COTTENMAX_QNAME_LOSS_GUARD", true)
        if (turbo) {
            o.put("COTTENMAX_FEC_DOWNLOAD_ENABLED", true)
            o.put("COTTENMAX_FEC_DATA_SHARDS", maxOf(o.optInt("COTTENMAX_FEC_DATA_SHARDS", 4), 10).coerceIn(2, 16))
            o.put("COTTENMAX_FEC_PARITY_SHARDS", maxOf(o.optInt("COTTENMAX_FEC_PARITY_SHARDS", 1), 2).coerceIn(1, 4))
        }
    } else {
        o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
        o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
        o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
    }
    if (max) {
        val userMax = m.optString("trafficProfile", "").lowercase()
        if (userMax.isBlank()) o.put("COTTENMAX_TRAFFIC_PROFILE", "full")
    }
}

private fun variantInt(obj: JSONObject, key: String, fallback: Int): Int {
    if (!obj.has(key)) return fallback
    val raw = obj.opt(key)
    return when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: fallback
        else -> fallback
    }
}

private fun looseBool(obj: JSONObject, key: String): Boolean {
    val raw = obj.opt(key) ?: return false
    return when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> raw.trim().lowercase() in setOf("true", "1", "yes", "on")
        else -> false
    }
}

private fun pickOption(obj: JSONObject, key: String, allowed: List<String>, fallback: String): String {
    val value = obj.optString(key).trim().lowercase()
    return if (value in allowed) value else fallback
}
