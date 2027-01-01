package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun dnsTunnelConfig(
    profile: Profile,
    type: String,
    dns: List<String>,
    systemDns: List<String>,
    resolverPool: List<String>,
    scanOnly: Boolean = false,
    speedMode: String = "balanced",
): JSONObject {
    val o = NativeSchema.initialConfig(profile)
    o.put("type", type)
    require(o.optString("domain").isNotBlank()) { UiText.get(R.string.ui_dns_profil_ne_zadan_domen) }
    if (type == "soar") {
        val zone = SoarConfig.normalizeZone(o.optString("domain"))
        require(SoarConfig.isValidZone(zone)) { UiText.get(R.string.ui_soar_nevernyy_domen) }
        val pub = o.optString("pubkey").ifBlank { o.optString("server_public_key") }.trim()
        val raw = SoarConfig.publicKey(pub) ?: error(UiText.get(R.string.ui_soar_nekorrektnyy_publichnyy_klyuch))
        o.put("domain", zone)
        o.put("server_public_key", java.util.Base64.getEncoder().encodeToString(raw))
        o.put("soar", applySoarSpeed(SoarConfig.normalize(o.optJSONObject("soar")), speedMode))
    }
    val profileResolvers = buildList {
        val array = o.optJSONArray("resolvers")
        if (array != null) {
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
    val inputResolvers = if (scanOnly) dns else profileResolvers + systemDns.ifEmpty { dns } + resolverPool
    val merged = if (scanOnly) {
        val exact = LinkedHashSet<String>()
        inputResolvers.forEach { raw ->
            val normalized = if (type == "soar") SoarConfig.normalizeResolver(raw) else DnsResolverPool.normalizeForScan(raw)
            if (normalized != null && (type != "slipstream" || !normalized.contains("://"))) exact.add(normalized)
        }
        exact.toList()
    } else {
        DnsResolverPool.merge(profileResolvers, systemDns.ifEmpty { dns }, type, resolverPool)
    }
    o.put("resolvers", JSONArray(merged))
    val system = if (scanOnly) emptyList() else DnsResolverPool.merge(emptyList(), systemDns.ifEmpty { dns }, type, emptyList())
    o.put("system_resolvers", JSONArray(if (scanOnly) emptyList() else system.ifEmpty { merged.take(8) }))
    if (type == "dnstt" || type == "vaydns") {
        if (o.optString("record_type").isBlank()) o.put("record_type", "txt")
        if (!o.has("clientid_size")) o.put("clientid_size", 2)
    }
    if (type == "slipstream" && !o.has("authoritative")) o.put("authoritative", false)
    if (type == "masterdns" || type == "cottendns" || type == "stormdns") {
        val enc = o.optString("encryption", "1").toIntOrNull()?.coerceIn(0, 5) ?: 1
        o.put("encryption", enc)
        val userOptions = o.optJSONObject("options")
        val generated = when (type) {
            "cottendns" -> cottenNativeOptions(o.optJSONObject("cotten") ?: JSONObject(), o.optString("domain"), speedMode)
            "stormdns" -> stormNativeOptions(speedMode)
            else -> masterNativeOptions()
        }
        if (userOptions != null) {
            for (key in userOptions.keys()) generated.put(key, userOptions.get(key))
        }
        if (scanOnly) {
            generated.put("STARTUP_MODE", "resolvers")
            generated.put("LOG_LEVEL", "INFO")
        }
        o.remove("cotten")
        o.put("options", generated)
    }
    for (key in listOf("backend.type", "backend.user", "backend.password", "backend.pk", "backend.method")) {
        val value = NativeSchema.getPath(o, key)?.toString().orEmpty()
        if (key == "backend.type" && value.isBlank() && type in setOf("dnstt", "vaydns", "slipstream")) {
            o.put("backend", (o.optJSONObject("backend") ?: JSONObject()).put("type", "socks"))
        }
    }
    return o
}

private fun masterNativeOptions(): JSONObject {
    val o = JSONObject()
    o.put("MIN_UPLOAD_MTU", 40)
    o.put("MIN_DOWNLOAD_MTU", 300)
    o.put("MAX_UPLOAD_MTU", 140)
    o.put("MAX_DOWNLOAD_MTU", 3000)
    o.put("MTU_TEST_RETRIES", 3)
    o.put("MTU_TEST_TIMEOUT", 2.5)
    o.put("MTU_TEST_PARALLELISM", 100)
    return o
}

internal fun normalizeSpeedMode(raw: String): String = when (raw.trim().lowercase()) {
    "fast", "turbo" -> raw.trim().lowercase()
    else -> "balanced"
}

private fun applySoarSpeed(soar: JSONObject, speedMode: String): JSONObject {
    val speed = normalizeSpeedMode(speedMode)
    if (speed == "balanced") return soar
    val turbo = speed == "turbo"
    soar.put("maxInflight", maxOf(soar.optInt("maxInflight", 128), if (turbo) 1024 else 256).coerceIn(8, 1024))
    soar.put("maxPathWindow", maxOf(soar.optInt("maxPathWindow", 32), if (turbo) 128 else 64).coerceIn(2, 128))
    soar.put("maxStreams", maxOf(soar.optInt("maxStreams", 128), if (turbo) 256 else 192).coerceIn(8, 256))
    soar.put("streamWindowKiB", maxOf(soar.optInt("streamWindowKiB", 256), if (turbo) 1024 else 512).coerceIn(64, 1024))
    soar.put("sendBufferKiB", maxOf(soar.optInt("sendBufferKiB", 64), if (turbo) 1024 else 256).coerceIn(32, 1024))
    soar.put("holdMs", minOf(soar.optInt("holdMs", 500), if (turbo) 100 else 150).coerceIn(100, 1500))
    soar.put("sessionIdleSeconds", maxOf(soar.optInt("sessionIdleSeconds", 90), 110).coerceIn(15, 110))
    soar.put("maxAnswer", 1232)
    return soar
}

private fun applyStormSpeed(o: JSONObject, speedMode: String) {
    val speed = normalizeSpeedMode(speedMode)
    if (speed == "balanced") return
    val turbo = speed == "turbo"
    o.put("UPLOAD_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 2)
    o.put("DOWNLOAD_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
    o.put("UPLOAD_SETUP_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
    o.put("DOWNLOAD_SETUP_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
    o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
    o.put("TUNNEL_PROCESS_WORKERS", if (turbo) 8 else 4)
    o.put("TUNNEL_READER_WORKERS", if (turbo) 4 else 2)
    o.put("TUNNEL_WRITER_WORKERS", if (turbo) 4 else 2)
    o.put("TX_CHANNEL_SIZE", if (turbo) 65536 else 16384)
    o.put("RX_CHANNEL_SIZE", if (turbo) 65536 else 16384)
    o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", if (turbo) 1024 else 512)
    o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
    o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", if (turbo) 512 else 256)
    o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", if (turbo) 4096 else 2048)
    o.put("MAX_ACTIVE_STREAMS", if (turbo) 8192 else 4096)
    o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
    o.put("ARQ_WINDOW_SIZE", if (turbo) 4096 else 2048)
    o.put("MAX_UPLOAD_MTU", if (turbo) 200 else 180)
    o.put("MAX_DOWNLOAD_MTU", 4000)
    o.put("COMPRESSION_MIN_SIZE", 128)
}

private fun stormNativeOptions(speedMode: String = "balanced"): JSONObject = JSONObject()
    .put("STARTUP_MODE", "resolvers")
    .put("MIN_UPLOAD_MTU", 40)
    .put("MIN_DOWNLOAD_MTU", 300)
    .put("MAX_UPLOAD_MTU", 140)
    .put("MAX_DOWNLOAD_MTU", 3000)
    .put("MTU_TEST_RETRIES_RESOLVERS", 3)
    .put("MTU_TEST_TIMEOUT_RESOLVERS", 2.5)
    .put("MTU_TEST_PARALLELISM_RESOLVERS", 100)
    .put("MTU_TEST_RETRIES_LOGS", 5)
    .put("MTU_TEST_TIMEOUT_LOGS", 2.5)
    .put("MTU_TEST_PARALLELISM_LOGS", 32)
    .put("RESOLVER_RATE_LIMIT_ENABLED", true)
    .put("DNS_RANDOMIZE_QUERY_ID", true)
    .put("DNS_QNAME_CASE_RANDOMIZATION", false)
    .put("RESOLVER_IGNORE_INJECTED_NXDOMAIN", true)
    .put("RESOLVER_UDP_CONNECTION_POOL_SIZE", 64)
    .put("STREAM_QUEUE_INITIAL_CAPACITY", 128)
    .put("ORPHAN_QUEUE_INITIAL_CAPACITY", 32)
    .put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", 256)
    .put("SOCKS_UDP_ASSOCIATE_READ_TIMEOUT_SECONDS", 30.0)
    .also { applyStormSpeed(it, speedMode) }
