package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

data class RaySubUserInfo(
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    val expireAtMs: Long = 0L,
)

data class RaySubHeadlines(
    val title: String = "",
    val supportUrl: String = "",
    val webPageUrl: String = "",
    val userInfo: RaySubUserInfo? = null,
    val intervalHours: Int = 0,
    val fragment: String = "",
)

object RaySubMeta {
    private val wrapperSchemes = setOf(
        "hiddify", "v2raytun", "v2rayng", "v2rayn", "v2ray", "clash", "clashmeta",
        "clash-verge", "sing-box", "happ", "streisand", "shadowrocket", "karing", "nekobox",
    )
    private const val MAX_TITLE = 80

    private fun isHttpUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    private fun wrapperCandidates(raw: String): List<String> {
        val rest = raw.substringAfter("://")
        val out = ArrayList<String>()
        val query = rest.substringAfter('?', "")
        if (query.isNotEmpty()) {
            XrayLinks.parseQuery(query).forEach { (key, value) ->
                if (key.lowercase() in setOf("url", "link", "sub", "subscription")) out += value.trim()
            }
        }
        val path = rest.substringBefore('?').trim('/')
        if (path.isNotEmpty()) {
            out += XrayLinks.percentDecode(path)
            out += XrayLinks.percentDecode(path.substringAfterLast('/'))
        }
        return out
    }

    fun unwrapUrl(raw: String): String {
        var current = raw.trim()
        repeat(3) {
            val scheme = current.substringBefore("://", "").lowercase()
            if (scheme !in wrapperSchemes) return if (isHttpUrl(current)) current else ""
            var next: String? = null
            for (candidate in wrapperCandidates(current)) {
                if (isHttpUrl(candidate)) { next = candidate; break }
                val decoded = XrayLinks.decodeBase64(candidate)?.trim()
                if (decoded != null && isHttpUrl(decoded)) { next = decoded; break }
            }
            if (next == null) return ""
            current = next
        }
        return if (isHttpUrl(current)) current else ""
    }

    fun titleFromBase64(raw: String): String {
        val value = raw.trim()
        if (!value.startsWith("base64:", ignoreCase = true)) return value
        return XrayLinks.decodeBase64(value.substringAfter(':')).orEmpty().trim()
    }

    fun filenameFromDisposition(raw: String): String {
        if (raw.isBlank()) return ""
        val star = Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(raw)?.groupValues?.getOrNull(1)
        if (star != null) return XrayLinks.percentDecode(star.trim().trim('"')).trim()
        val plain = Regex("""filename\s*=\s*"([^"]+)"""").find(raw)?.groupValues?.getOrNull(1)
            ?: Regex("""filename\s*=\s*([^;]+)""").find(raw)?.groupValues?.getOrNull(1)?.trim()
        return plain.orEmpty().trim().trim('"')
    }

    fun parseIntervalHours(raw: String): Int {
        val value = raw.trim().toDoubleOrNull() ?: return 0
        if (value <= 0) return 0
        return kotlin.math.ceil(value).toInt().coerceIn(1, 168)
    }

    fun parseUserInfo(raw: String): RaySubUserInfo? {
        if (raw.isBlank()) return null
        val map = LinkedHashMap<String, String>()
        raw.split(';', ',').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) map[part.substring(0, idx).trim().lowercase()] = part.substring(idx + 1).trim()
        }
        val upload = map["upload"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val download = map["download"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val total = map["total"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val expireRaw = map["expire"]?.toLongOrNull() ?: 0L
        val expire = validateExpire(if (expireRaw in 946_684_800L..9_999_999_999L) expireRaw * 1000L else expireRaw)
        return RaySubUserInfo(upload, download, total, expire)
    }

    private fun validateExpire(value: Long): Long =
        if (value in 1_000_000_000_000L..9_999_999_999_999L) value else 0L

    private fun headlineValue(raw: String): String {
        val v = raw.trim().trim('"', '\'')
        return titleFromBase64(v).trim()
    }

    fun parseHeadlines(body: String): RaySubHeadlines {
        var title = ""
        var support = ""
        var web = ""
        var userInfo: RaySubUserInfo? = null
        var interval = 0
        var fragment = ""
        val lines = body.take(16_384).lineSequence().take(24)
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (!line.startsWith("#") && !line.startsWith("//")) continue
            val content = line.removePrefix("//").removePrefix("#").trim()
            val idx = content.indexOf(':')
            if (idx <= 0) continue
            val key = content.substring(0, idx).trim().lowercase()
            val value = content.substring(idx + 1).trim()
            when (key) {
                "profile-title" -> if (title.isEmpty()) title = headlineValue(value)
                "profile-web-page-url" -> if (web.isEmpty()) web = value
                "support-url" -> if (support.isEmpty()) support = value
                "subscription-userinfo" -> if (userInfo == null) userInfo = parseUserInfo(value)
                "profile-update-interval", "x-profile-update-interval" -> if (interval == 0) interval = parseIntervalHours(value)
                "fragment" -> if (fragment.isEmpty()) fragment = value
            }
        }
        return RaySubHeadlines(
            title = title.take(MAX_TITLE),
            supportUrl = support.take(512),
            webPageUrl = web.take(512),
            userInfo = userInfo,
            intervalHours = interval,
            fragment = fragment.take(120),
        )
    }

    fun hwidForHost(base: String, host: String): String {
        val value = base.trim()
        if (value.isEmpty()) return ""
        val key = host.trim().lowercase()
        if (key.isEmpty()) return value
        val digest = MessageDigest.getInstance("SHA-256").digest((value + "|" + key).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun randomHwid(): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val random = java.security.SecureRandom()
        return buildString(24) { repeat(24) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0"
        val units = listOf(UiText.get(R.string.ui_b_3b677e), UiText.get(R.string.ui_kb), UiText.get(R.string.ui_mb), UiText.get(R.string.ui_gb), UiText.get(R.string.ui_tb))
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024.0 && index < units.lastIndex) {
            value /= 1024.0
            index++
        }
        return if (index == 0) "${bytes} ${units[index]}" else String.format(java.util.Locale.US, "%.1f %s", value, units[index])
    }

    fun quotaText(upload: Long, download: Long, total: Long): String {
        val used = (upload + download).coerceAtLeast(0L)
        if (upload == 0L && download == 0L && total == 0L) return ""
        return if (total > 0L) UiText.get(R.string.ui_iz_40ddd2, formatBytes(used), formatBytes(total)) else "${formatBytes(used)}"
    }

    fun subscriptionJson(sub: RaySubscription): JSONObject = sub.toJson()
}
