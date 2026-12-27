package dev.framecraft.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

data class DnsSubscription(
    val id: String = "",
    val url: String = "",
    val name: String = "",
    val allowHttp: Boolean = false,
    val autoUpdate: Boolean = true,
    val intervalHours: Int = 12,
    val updatedAtMs: Long = 0L,
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expiresAtMs: Long = 0L,
    val profileIds: List<String> = emptyList(),
    val lastError: String = "",
) {
    val usedBytes: Long get() = (uploadBytes + downloadBytes).coerceAtLeast(0L)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("url", url)
        put("name", name)
        put("allowHttp", allowHttp)
        put("autoUpdate", autoUpdate)
        put("intervalHours", intervalHours.coerceIn(1, 168))
        put("updatedAtMs", updatedAtMs)
        put("uploadBytes", uploadBytes)
        put("downloadBytes", downloadBytes)
        put("totalBytes", totalBytes)
        put("expiresAtMs", expiresAtMs)
        put("profileIds", JSONArray(profileIds))
        if (lastError.isNotBlank()) put("lastError", lastError)
    }

    companion object {
        fun fromJson(o: JSONObject): DnsSubscription? {
            val url = o.optString("url").trim()
            if (url.isBlank()) return null
            return DnsSubscription(
                id = o.optString("id").ifBlank { DnsSubscriptions.subscriptionId(url) },
                url = url,
                name = o.optString("name"),
                allowHttp = o.optBoolean("allowHttp", false),
                autoUpdate = o.optBoolean("autoUpdate", true),
                intervalHours = o.optInt("intervalHours", 12).coerceIn(1, 168),
                updatedAtMs = o.optLong("updatedAtMs"),
                uploadBytes = o.optLong("uploadBytes").coerceAtLeast(0),
                downloadBytes = o.optLong("downloadBytes").coerceAtLeast(0),
                totalBytes = o.optLong("totalBytes").coerceAtLeast(0),
                expiresAtMs = o.optLong("expiresAtMs").coerceAtLeast(0),
                profileIds = o.optJSONArray("profileIds")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                lastError = o.optString("lastError"),
            )
        }
    }
}

data class DnsSubscriptionFetch(
    val source: DnsSubscription,
    val profiles: List<Profile>,
)

object DnsSubscriptions {
    private const val MAX_BYTES = 1024 * 1024
    private const val MAX_PROFILES = 128
    private const val MAX_REDIRECTS = 3
    private const val USER_AGENT = "FrameCraft/1.0"
    private val dnsSchemes = setOf("dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet", "slipnet-enc", "dns", "whitedns")

    fun canonicalUrl(raw: String, allowHttp: Boolean): String {
        val value = raw.trim()
        require(value.length in 1..4096) { "Некорректная длина адреса подписки" }
        val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException("Некорректный адрес подписки") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "Адрес подписки должен начинаться с https:// или http://" }
        require(scheme == "https" || allowHttp) { "HTTP не шифруется. Подтвердите разрешение на HTTP для этой подписки" }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null) { "Некорректный адрес подписки" }
        val port = uri.port
        require(port == -1 || port in 1..65535) { "Некорректный порт подписки" }
        val host = uri.host.lowercase().let { if (it.contains(':') && !it.startsWith("[")) "[$it]" else it }
        val normalizedPort = if (port == -1 || (scheme == "https" && port == 443) || (scheme == "http" && port == 80)) "" else ":$port"
        val path = uri.rawPath.takeIf { !it.isNullOrEmpty() } ?: "/"
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "$scheme://$host$normalizedPort$path$query"
    }

    fun subscriptionId(url: String): String = "sub-" + hashHex(url).take(16)

    fun maskUrl(raw: String): String = runCatching {
        val uri = URI(raw)
        val host = uri.host.orEmpty()
        val path = uri.rawPath.orEmpty()
        val tail = if (path.length > 8) path.take(4) + "…" + path.takeLast(3) else path
        "${uri.scheme}://$host$tail"
    }.getOrDefault("подписка")

    fun fetch(url: String, allowHttp: Boolean): DnsSubscriptionFetch {
        val canonical = canonicalUrl(url, allowHttp)
        var target = URI(canonical)
        val deadline = System.nanoTime() + 60_000_000_000L
        var redirects = 0
        while (true) {
            require(System.nanoTime() < deadline) { "Загрузка подписки превысила лимит времени" }
            val connection = target.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("Accept", "text/plain, */*")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", USER_AGENT)
                val code = runCatching { connection.responseCode }.getOrElse { error ->
                    throw IllegalStateException("Не удалось загрузить подписку. Проверьте соединение и HTTPS-сертификат: ${error.message ?: "сеть"}")
                }
                if (code in listOf(301, 302, 303, 307, 308)) {
                    require(redirects < MAX_REDIRECTS) { "Слишком много перенаправлений подписки" }
                    val location = connection.getHeaderField("Location") ?: error("Перенаправление без адреса")
                    val nextRaw = target.resolve(location).toString()
                    val next = URI(canonicalUrl(nextRaw, allowHttp))
                    require(!(target.scheme.equals("https", true) && next.scheme.equals("http", true))) {
                        "HTTPS-подписка не может перенаправлять на HTTP"
                    }
                    target = next
                    redirects++
                    continue
                }
                require(code == 200) {
                    when (code) {
                        401, 403 -> "Подписка не работает: аккаунт отключён, истёк или закончился трафик (HTTP $code)"
                        404, 410 -> "Ссылка подписки отозвана или не существует (HTTP $code)"
                        else -> "Сервер подписки вернул HTTP $code"
                    }
                }
                require(connection.contentLengthLong <= MAX_BYTES) { "Подписка больше 1 МиБ" }
                val bytes = connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (out.size() <= MAX_BYTES) {
                        require(System.nanoTime() < deadline) { "Загрузка подписки превысила лимит времени" }
                        val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - out.size()))
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
                require(bytes.size <= MAX_BYTES) { "Подписка больше 1 МиБ" }
                val headers = mapOf(
                    "subscription-userinfo" to connection.getHeaderField("Subscription-Userinfo").orEmpty(),
                    "profile-update-interval" to connection.getHeaderField("Profile-Update-Interval").orEmpty(),
                )
                return parseDocument(canonical, bytes.toString(Charsets.UTF_8), headers, allowHttp)
            } catch (error: java.io.IOException) {
                throw IllegalStateException("Не удалось загрузить подписку. Проверьте соединение и HTTPS-сертификат")
            } finally {
                connection.disconnect()
            }
        }
    }

    fun parseDocument(url: String, body: String, headers: Map<String, String>, allowHttp: Boolean, now: Long = System.currentTimeMillis()): DnsSubscriptionFetch {
        val canonical = canonicalUrl(url, allowHttp)
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Подписка больше 1 МиБ" }
        val trimmed = body.trim().removePrefix("\uFEFF")
        require(trimmed.isNotEmpty()) { "Подписка пуста" }
        val rawLines = trimmed.lines().map { it.trim() }
        val title = rawLines.firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim().orEmpty()
        val content = rawLines.filter { it.isNotEmpty() && !it.startsWith("#") }.joinToString("\n")
        require(content.isNotEmpty()) { "Подписка не содержит профилей" }
        val text = if (looksLikeLinks(content)) content else decodeBase64(content)
        val links = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        require(links.size in 1..MAX_PROFILES) { "Подписка должна содержать от 1 до $MAX_PROFILES профилей" }
        val ids = mutableSetOf<String>()
        val profiles = links.mapIndexed { index, link ->
            val profile = runCatching { LinkParser.parse(link) }.getOrElse { error ->
                throw IllegalArgumentException("Строка ${index + 1}: ${error.message ?: "не удалось разобрать профиль"}")
            }
            require(profile.protocol.lowercase() in dnsSchemes) { "Строка ${index + 1}: не DNS-профиль (${profile.protocol})" }
            val remote = remoteKey(link, profile, links.size)
            require(ids.add(remote)) { "Подписка содержит повторяющиеся профили" }
            val id = "subdns-${hashHex(canonical).take(12)}-${hashHex(remote).take(12)}"
            profile.copy(id = id, name = profile.name.ifBlank { profile.server.host.ifBlank { "DNS ${index + 1}" } })
        }
        val lowerHeaders = headers.mapKeys { it.key.lowercase() }
        val userInfo = parseUserInfo(lowerHeaders["subscription-userinfo"].orEmpty())
        val interval = lowerHeaders["profile-update-interval"]?.trim()?.toIntOrNull()?.coerceIn(1, 168) ?: 12
        val source = DnsSubscription(
            id = subscriptionId(canonical),
            url = canonical,
            name = title.take(64).ifBlank { "Подписка ${maskUrl(canonical)}" },
            allowHttp = allowHttp,
            autoUpdate = true,
            intervalHours = interval,
            updatedAtMs = now,
            uploadBytes = userInfo.upload,
            downloadBytes = userInfo.download,
            totalBytes = userInfo.total,
            expiresAtMs = userInfo.expiresAtMs,
            profileIds = profiles.map { it.id },
        )
        return DnsSubscriptionFetch(source, profiles)
    }

    private data class UserInfo(val upload: Long = 0, val download: Long = 0, val total: Long = 0, val expiresAtMs: Long = 0)

    private fun parseUserInfo(value: String): UserInfo {
        var upload = 0L
        var download = 0L
        var total = 0L
        var expire = 0L
        value.split(';').forEach { part ->
            val fields = part.trim().split('=', limit = 2)
            if (fields.size != 2) return@forEach
            val number = fields[1].trim().toLongOrNull()?.coerceAtLeast(0L) ?: return@forEach
            when (fields[0].trim().lowercase()) {
                "upload" -> upload = number
                "download" -> download = number
                "total" -> total = number
                "expire" -> expire = if (number <= Long.MAX_VALUE / 1000) number * 1000 else 0
            }
        }
        return UserInfo(upload, download, total, expire)
    }

    private fun looksLikeLinks(text: String): Boolean {
        val schemes = dnsSchemes.joinToString("|")
        return Regex("^(?:$schemes)://", RegexOption.IGNORE_CASE).containsMatchIn(text.lines().firstOrNull { it.isNotBlank() }.orEmpty().trim())
    }

    private fun decodeBase64(value: String): String {
        val clean = value.filterNot(Char::isWhitespace).trimEnd('=')
        require(clean.isNotEmpty()) { "Подписка не является списком профилей или base64" }
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }
            .recoverCatching { Base64.getUrlDecoder().decode(padded) }
            .getOrElse { throw IllegalArgumentException("Подписка не является списком профилей или корректным base64") }
        return String(bytes, Charsets.UTF_8)
    }

    private fun remoteKey(link: String, profile: Profile, total: Int): String {
        val payload = link.substringAfter("://", "").substringBefore('#').substringBefore('?').trim()
        val decoded = runCatching {
            val padded = payload.trimEnd('=').let { it + "=".repeat((4 - it.length % 4) % 4) }
            val bytes = runCatching { Base64.getUrlDecoder().decode(padded) }
                .recoverCatching { Base64.getDecoder().decode(padded) }
                .getOrThrow()
            String(bytes, Charsets.UTF_8)
        }.getOrNull()
        val profileId = decoded?.let { runCatching { JSONObject(it).optJSONObject("profile")?.optString("id") }.getOrNull() }.orEmpty()
        if (profileId.isNotBlank() && profileId.length <= 128) return profileId
        return if (total == 1) "single" else "${profile.protocol}:${profile.server.host}:${profile.name}:${hashHex(profile.carrierConfig).take(16)}"
    }

    private fun hashHex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }

    fun dueForUpdate(subscription: DnsSubscription, now: Long = System.currentTimeMillis()): Boolean {
        if (!subscription.autoUpdate) return false
        if (subscription.updatedAtMs <= 0L) return true
        val interval = subscription.intervalHours.coerceIn(1, 168) * 3_600_000L
        return now - subscription.updatedAtMs >= interval
    }
}
