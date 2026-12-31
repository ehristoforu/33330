package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

object RayConfig {
    const val USER_AUTO = "auto"
    const val USER_MANUAL = "manual"
    const val ENGINE_AUTO = "auto"
    const val PROTECT_NONE = "none"
    const val PROTECT_WARP = "warp"
    const val PROTECT_CDN = "cdn"
    const val WARP_AUTO = "auto"
    const val WARP_MASQUE = "masque"
    const val WARP_AWG = "awg"
    const val BALANCER_AUTO = "auto"
    const val BALANCER_URLTEST = "urltest"
    const val BALANCER_MANUAL = "manual"
    const val GROUP_AUTO = "auto"
    const val GROUP_WIFI = "wifi"
    const val GROUP_LTE = "lte"
    private val directSuffixes = listOf(".ru", ".su", ".рф", ".xn--p1ai")

    fun normalizeUserMode(raw: String): String =
        if (raw.trim().lowercase() == USER_MANUAL) USER_MANUAL else USER_AUTO

    fun normalizeEngine(raw: String): String = when (raw.trim().lowercase()) {
        XrayCatalog.ENGINE_XRAY, "x-ray" -> XrayCatalog.ENGINE_XRAY
        XrayCatalog.ENGINE_SINGBOX, "sing_box", "sing-box" -> XrayCatalog.ENGINE_SINGBOX
        else -> ENGINE_AUTO
    }

    fun engineLabel(raw: String): String = when (normalizeEngine(raw)) {
        XrayCatalog.ENGINE_XRAY -> "Xray"
        XrayCatalog.ENGINE_SINGBOX -> "sing-box"
        else -> "Авто"
    }

    fun normalizeProtection(raw: String): String = when (raw.trim().lowercase()) {
        PROTECT_WARP -> PROTECT_WARP
        PROTECT_CDN, "cloudflare" -> PROTECT_CDN
        else -> PROTECT_NONE
    }

    fun protectionLabel(raw: String): String = when (normalizeProtection(raw)) {
        PROTECT_WARP -> "WARP"
        PROTECT_CDN -> "CDN CF"
        else -> "Без защиты"
    }

    fun normalizeWarpTransport(raw: String): String = when (raw.trim().lowercase()) {
        WARP_AUTO -> WARP_AUTO
        WARP_AWG, "amneziawg" -> WARP_AWG
        else -> WARP_MASQUE
    }

    fun warpTransportLabel(raw: String): String = when (normalizeWarpTransport(raw)) {
        WARP_AUTO -> "Авто"
        WARP_AWG -> "AWG"
        else -> "MASQUE"
    }

    fun normalizeBalancer(raw: String): String = when (raw.trim().lowercase()) {
        BALANCER_URLTEST, "fastest" -> BALANCER_URLTEST
        BALANCER_MANUAL, "selector" -> BALANCER_MANUAL
        else -> BALANCER_AUTO
    }

    fun balancerLabel(raw: String): String = when (normalizeBalancer(raw)) {
        BALANCER_URLTEST -> "Лучший"
        BALANCER_MANUAL -> "Вручную"
        else -> "Балансер"
    }

    fun normalizeAutoExpected(raw: Int): Int = raw.coerceIn(1, 10)

    fun normalizeAutoTolerance(raw: Int): Int = raw.coerceIn(50, 2_000)

    fun normalizeAutoInterval(raw: Int): Int = raw.coerceIn(10, 600)

    fun normalizeFullUrl(raw: String): String = RaySubMeta.unwrapUrl(raw)

    fun cdnEdges(raw: String): List<String> =
        raw.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun normalizeSubscriptionGroup(raw: String): String = when (raw.trim().lowercase()) {
        GROUP_WIFI -> GROUP_WIFI
        GROUP_LTE -> GROUP_LTE
        else -> GROUP_AUTO
    }

    fun subscriptionGroupLabel(raw: String): String = when (normalizeSubscriptionGroup(raw)) {
        GROUP_WIFI -> "Wi-Fi"
        GROUP_LTE -> "LTE"
        else -> "Авто"
    }

    fun isRussianHost(host: String): Boolean {
        val value = host.trim().lowercase().trimEnd('.')
        return value.isNotEmpty() && directSuffixes.any { value == it.removePrefix(".") || value.endsWith(it) }
    }

    fun hostOf(url: String): String = runCatching { URI(url.trim()).host.orEmpty() }.getOrNull().orEmpty()
}

data class RayBuildOptions(
    val engine: String = RayConfig.ENGINE_AUTO,
    val balancer: String = RayConfig.BALANCER_AUTO,
    val selectedFingerprint: String = "",
    val chainPort: Int = 0,
    val tlsFragment: Boolean = false,
    val blockQuic: Boolean = false,
    val autoExpected: Int = 3,
    val autoToleranceMs: Int = 300,
    val autoIntervalSec: Int = 60,
    val remoteDns: String = "https://1.1.1.1/dns-query",
    val routeRules: String = "",
)

data class RaySubscription(
    val id: String,
    val name: String,
    val url: String,
    val group: String = RayConfig.GROUP_AUTO,
    val enabled: Boolean = true,
    val intervalHours: Int = 6,
    val lastAttemptMs: Long = 0L,
    val lastOkMs: Long = 0L,
    val nodeCount: Int = 0,
    val error: String = "",
    val customInterval: Boolean = false,
    val etag: String = "",
    val lastModified: String = "",
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireAtMs: Long = 0L,
    val supportUrl: String = "",
    val webPageUrl: String = "",
    val serverFragment: String = "",
    val autoName: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("url", url)
        .put("group", group)
        .put("enabled", enabled)
        .put("intervalHours", intervalHours)
        .put("lastAttemptMs", lastAttemptMs)
        .put("lastOkMs", lastOkMs)
        .put("nodeCount", nodeCount)
        .put("error", error)
        .put("customInterval", customInterval)
        .put("etag", etag)
        .put("lastModified", lastModified)
        .put("uploadBytes", uploadBytes)
        .put("downloadBytes", downloadBytes)
        .put("totalBytes", totalBytes)
        .put("expireAtMs", expireAtMs)
        .put("supportUrl", supportUrl)
        .put("webPageUrl", webPageUrl)
        .put("serverFragment", serverFragment)
        .put("autoName", autoName)

    companion object {
        fun fromJson(o: JSONObject): RaySubscription? {
            val url = RayConfig.normalizeFullUrl(o.optString("url"))
            if (url.isEmpty()) return null
            val id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
            val host = RayConfig.hostOf(url)
            val name = o.optString("name").trim().ifEmpty { host.ifBlank { "Подписка" } }.take(80)
            return RaySubscription(
                id = id,
                name = name,
                url = url,
                group = RayConfig.normalizeSubscriptionGroup(o.optString("group")),
                enabled = o.optBoolean("enabled", true),
                intervalHours = o.optInt("intervalHours", 6).coerceIn(1, 168),
                lastAttemptMs = o.optLong("lastAttemptMs", 0L).coerceAtLeast(0L),
                lastOkMs = o.optLong("lastOkMs", 0L).coerceAtLeast(0L),
                nodeCount = o.optInt("nodeCount", 0).coerceAtLeast(0),
                error = o.optString("error").trim().take(120),
                customInterval = o.optBoolean("customInterval", false),
                etag = o.optString("etag").trim().take(200),
                lastModified = o.optString("lastModified").trim().take(120),
                uploadBytes = o.optLong("uploadBytes", 0L).coerceAtLeast(0L),
                downloadBytes = o.optLong("downloadBytes", 0L).coerceAtLeast(0L),
                totalBytes = o.optLong("totalBytes", 0L).coerceAtLeast(0L),
                expireAtMs = o.optLong("expireAtMs", 0L).coerceAtLeast(0L),
                supportUrl = o.optString("supportUrl").trim().take(512),
                webPageUrl = o.optString("webPageUrl").trim().take(512),
                serverFragment = o.optString("serverFragment").trim().take(120),
                autoName = o.optBoolean("autoName", true),
            )
        }

        fun validUrl(raw: String): Boolean {
            val trimmed = RayConfig.normalizeFullUrl(raw)
            if (trimmed.isEmpty() || trimmed.length > 2048 || trimmed.any { it.isWhitespace() }) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase().orEmpty()
            return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }
    }
}

data class RayKey(
    val id: String,
    val name: String,
    val raw: String,
    val enabled: Boolean = true,
    val nodeCount: Int = 0,
    val addedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("raw", raw)
        .put("enabled", enabled)
        .put("nodeCount", nodeCount)
        .put("addedAtMs", addedAtMs)

    companion object {
        fun fromJson(o: JSONObject): RayKey? {
            val raw = o.optString("raw").trim()
            if (raw.isEmpty() || raw.length > 256_000) return null
            val id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
            val name = o.optString("name").trim().ifEmpty { "Ключ" }.take(80)
            return RayKey(
                id = id,
                name = name,
                raw = raw,
                enabled = o.optBoolean("enabled", true),
                nodeCount = o.optInt("nodeCount", 0).coerceAtLeast(0),
                addedAtMs = o.optLong("addedAtMs", 0L).coerceAtLeast(0L),
            )
        }
    }
}

data class RayLibrary(
    val version: Int = 1,
    val subscriptions: List<RaySubscription> = emptyList(),
    val keys: List<RayKey> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("subscriptions", JSONArray().apply { subscriptions.forEach { put(it.toJson()) } })
        .put("keys", JSONArray().apply { keys.forEach { put(it.toJson()) } })

    fun upsertSubscription(sub: RaySubscription): RayLibrary =
        copy(subscriptions = subscriptions.filterNot { it.id == sub.id } + sub)

    fun removeSubscription(id: String): RayLibrary = copy(subscriptions = subscriptions.filterNot { it.id == id })

    fun upsertKey(key: RayKey): RayLibrary = copy(keys = keys.filterNot { it.id == key.id } + key)

    fun removeKey(id: String): RayLibrary = copy(keys = keys.filterNot { it.id == id })

    companion object {
        fun fromJson(obj: JSONObject?): RayLibrary {
            if (obj == null) return RayLibrary()
            val subs = ArrayList<RaySubscription>()
            obj.optJSONArray("subscriptions")?.let { array ->
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    RaySubscription.fromJson(o)?.let { sub -> if (subs.none { it.id == sub.id }) subs.add(sub) }
                }
            }
            val keys = ArrayList<RayKey>()
            obj.optJSONArray("keys")?.let { array ->
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    RayKey.fromJson(o)?.let { key -> if (keys.none { it.id == key.id }) keys.add(key) }
                }
            }
            return RayLibrary(1, subs, keys)
        }
    }
}
