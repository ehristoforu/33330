package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.TgRemoteProxy
import org.json.JSONObject
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

data class TgParsedMessage(
    val proxies: List<TgRemoteProxy>,
    val updatedText: String = "",
)

data class TgCheckResult(
    val index: Int,
    val ok: Boolean,
    val pingMs: Long = 0L,
    val error: String = "",
)

object TgRemoteParser {
    private val proxyLink = Regex("""(?i)(?:tg://proxy\?|https?://(?:t\.me|telegram\.me)/proxy\?)[^\s<>"']+""")
    private val updated = Regex("""(?i)Обновлено\s*:\s*([^<\n\r]+)""")
    private val entity = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")

    fun defaultExtraUrls(): List<String> = listOf(
        dev.framecraft.app.data.TG_REMOTE_EXTRA_URL_1,
        dev.framecraft.app.data.TG_REMOTE_EXTRA_URL_2,
    )

    fun customSourceUrls(raw: String): List<String> = raw.lines()
        .flatMap { it.split(',', ';', ' ') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { value ->
            val url = value.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
                ?: return@mapNotNull null
            val parsed = runCatching { URL(url) }.getOrNull() ?: return@mapNotNull null
            parsed.host?.takeIf { it.isNotBlank() && !it.contains(' ') }?.let { value }
        }
        .distinct()

    fun parseHtml(html: String): TgParsedMessage {
        val decoded = decodeEntities(html)
        val updatedText = updated.find(decoded)?.groupValues?.get(1)?.trim().orEmpty()
        return TgParsedMessage(parseProxies(decoded), updatedText)
    }

    fun mirrorUrls(rawUrl: String): List<String> {
        val url = rawUrl.trim()
        val out = mutableListOf(url)
        val parsed = runCatching { URL(url) }.getOrNull() ?: return out
        if (!parsed.host.equals("raw.githubusercontent.com", ignoreCase = true)) return out
        val segments = parsed.path.split('/').filter { it.isNotBlank() }
        if (segments.size < 4) return out
        val owner = segments[0]
        val repo = segments[1]
        val ref = if (segments[2] == "refs" && segments.size >= 6 && segments[3] in listOf("heads", "tags")) {
            "refs/${segments[3]}/${segments[4]}"
        } else {
            segments[2]
        }
        val pathStart = if (segments[2] == "refs") 5 else 3
        if (pathStart >= segments.size) return out
        val path = segments.subList(pathStart, segments.size).joinToString("/")
        val shortRef = ref.removePrefix("refs/heads/").removePrefix("refs/tags/")
        out += "https://cdn.jsdelivr.net/gh/$owner/$repo@$shortRef/$path"
        out += "https://raw.gitmirror.com/$owner/$repo/$ref/$path"
        out += "https://ghfast.top/https://raw.githubusercontent.com/$owner/$repo/$ref/$path"
        out += "https://ghproxy.net/https://raw.githubusercontent.com/$owner/$repo/$ref/$path"
        return out.distinct()
    }

    fun embedUrl(rawUrl: String): String {
        val url = runCatching { URL(rawUrl) }.getOrNull() ?: return rawUrl
        val parts = url.path.split('/').filter { it.isNotBlank() }
        val cleaned = if (parts.firstOrNull() == "s") parts.drop(1) else parts
        if (cleaned.size < 2) return rawUrl
        val channel = cleaned.first()
        val message = cleaned.last()
        if (channel == "c") return rawUrl
        return "https://t.me/$channel/$message?embed=1&mode=tme"
    }

    fun fallbackUrls(rawUrl: String): List<String> {
        val embed = embedUrl(rawUrl)
        val normalized = rawUrl.trim()
        val url = runCatching { URL(normalized) }.getOrNull()
        val parts = url?.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val cleaned = if (parts.firstOrNull() == "s") parts.drop(1) else parts
        val alt = if (cleaned.size >= 2 && cleaned.first() != "c") {
            "https://t.me/s/${cleaned.first()}/${cleaned.last()}"
        } else {
            ""
        }
        return listOf(embed, alt, normalized).filter { it.isNotBlank() }.distinct()
    }

    fun decodeEntities(text: String): String = entity.replace(text) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x", ignoreCase = true) -> body.substring(2).toIntOrNull(16)?.let { value -> codePoint(value) }
            body.startsWith("#") -> body.substring(1).toIntOrNull()?.let { value -> codePoint(value) }
            body == "amp" -> "&"
            body == "lt" -> "<"
            body == "gt" -> ">"
            body == "quot" -> "\""
            body == "apos" -> "'"
            body == "nbsp" -> " "
            else -> null
        } ?: match.value
    }

    private fun codePoint(value: Int): String? {
        if (value < 0 || value > 0x10FFFF || value in 0xD800..0xDFFF) return null
        return String(Character.toChars(value))
    }

    fun parseProxies(text: String): List<TgRemoteProxy> {
        val result = LinkedHashMap<String, TgRemoteProxy>()
        for (match in proxyLink.findAll(text)) {
            val proxy = parseProxyLink(match.value) ?: continue
            if (proxy.key !in result) result[proxy.key] = proxy
        }
        return result.values.toList()
    }

    fun parseProxyLink(raw: String): TgRemoteProxy? {
        val link = raw.trim().replace(".&", "&").trimEnd('.', ',', ';', ')', ']', '}')
        val queryStart = link.indexOf('?')
        if (queryStart < 0) return null
        val query = link.substring(queryStart + 1).substringBefore('#')
        val params = HashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = part.substring(0, eq).lowercase(Locale.US)
            val value = percentDecode(part.substring(eq + 1))
            params[key] = value
        }
        val server = params["server"]?.trim()?.lowercase(Locale.US).orEmpty()
        if (server.isEmpty() || server.any { it.isWhitespace() || it == '/' || it == '?' || it == '#' }) return null
        val port = params["port"]?.trim()?.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        val secret = params["secret"]?.trim().orEmpty()
        if (secret.isEmpty() || secret.any { it.isWhitespace() }) return null
        if (secret.length > 170 || secret.contains("AAAAAAAAAAAAAAAAAAAA")) return null
        return TgRemoteProxy(server = server, port = port, secret = secret)
    }

    private fun percentDecode(value: String): String =
        runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

    fun sort(proxies: List<TgRemoteProxy>, hideDead: Boolean): List<TgRemoteProxy> {
        val filtered = if (hideDead) proxies.filter { it.alive || !it.checked } else proxies
        return filtered.sortedWith(
            compareBy<TgRemoteProxy> {
                when {
                    it.alive -> 0
                    !it.checked -> 1
                    else -> 2
                }
            }.thenBy { if (it.alive) it.pingMs else Long.MAX_VALUE }
                .thenBy { it.server }
                .thenBy { it.port },
        )
    }

    fun parseResultLine(line: String): TgCheckResult? {
        return try {
            val o = JSONObject(line)
            if (!o.has("index")) null else TgCheckResult(
                index = o.optInt("index", -1),
                ok = o.optBoolean("ok", false),
                pingMs = o.optLong("ping", 0L),
                error = o.optString("error", ""),
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun buildLink(proxy: TgRemoteProxy): String =
        "tg://proxy?server=${encode(proxy.server)}&port=${proxy.port}&secret=${encode(proxy.secret)}"

    fun tagFor(proxy: TgRemoteProxy): String = tagFor(proxy.key)

    fun tagFor(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.take(2).joinToString("") { "%02x".format(it.toInt() and 0xFF) }.take(4).uppercase(Locale.US)
    }

    fun flagFor(country: String): String {
        val code = country.trim().uppercase(Locale.US)
        if (code.length != 2 || code.any { it !in 'A'..'Z' }) return "\uD83C\uDF10"
        return buildString {
            for (ch in code) appendCodePoint(0x1F1E6 + (ch - 'A'))
        }
    }

    fun displayName(proxy: TgRemoteProxy): String =
        "${flagFor(proxy.country)} FrameCraft #${tagFor(proxy)}"

    fun maskSecret(secret: String): String =
        if (secret.length <= 8) "••••" else "${secret.take(6)}…"

    private fun encode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
                out.append(ch)
            } else {
                out.append('%').append("%02X".format(c))
            }
        }
        return out.toString()
    }

    fun ageLabel(ms: Long, now: Long = System.currentTimeMillis()): String {
        if (ms <= 0L) return UiText.get(R.string.ui_esche_ne_bylo)
        val sec = ((now - ms) / 1000).coerceAtLeast(0)
        return when {
            sec < 60 -> UiText.get(R.string.ui_tolko_chto)
            sec < 3600 -> UiText.get(R.string.ui_min_nazad, sec / 60)
            sec < 86_400 -> UiText.get(R.string.ui_ch_nazad, sec / 3600)
            else -> UiText.get(R.string.ui_dn_nazad, sec / 86_400)
        }
    }
}
