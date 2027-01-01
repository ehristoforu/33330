package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        require(value.length in 1..4096) { UiText.get(R.string.ui_nekorrektnaya_dlina_adresa_podpiski) }
        val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException(UiText.get(R.string.ui_nekorrektnyy_adres_podpiski)) }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { UiText.get(R.string.ui_adres_podpiski_dolzhen_nachinatsya_s_https_ili_h) }
        require(scheme == "https" || allowHttp) { UiText.get(R.string.ui_http_ne_shifruetsya_podtverdite_razreshenie_na_h) }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null) { UiText.get(R.string.ui_nekorrektnyy_adres_podpiski) }
        val port = uri.port
        require(port == -1 || port in 1..65535) { UiText.get(R.string.ui_nekorrektnyy_port_podpiski) }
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
    }.getOrDefault(UiText.get(R.string.ui_podpiska_e8b1d5))

    fun fetch(url: String, allowHttp: Boolean): DnsSubscriptionFetch {
        val canonical = canonicalUrl(url, allowHttp)
        var target = URI(canonical)
        val deadline = System.nanoTime() + 60_000_000_000L
        var redirects = 0
        while (true) {
            require(System.nanoTime() < deadline) { UiText.get(R.string.ui_zagruzka_podpiski_prevysila_limit_vremeni) }
            val connection = target.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("Accept", "text/plain, */*")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", USER_AGENT)
                val code = runCatching { connection.responseCode }.getOrElse { error ->
                    throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_zagruzit_podpisku_proverte_soedinenie, error.message ?: UiText.get(R.string.ui_set_1fd530)))
                }
                if (code in listOf(301, 302, 303, 307, 308)) {
                    require(redirects < MAX_REDIRECTS) { UiText.get(R.string.ui_slishkom_mnogo_perenapravleniy_podpiski) }
                    val location = connection.getHeaderField("Location") ?: error(UiText.get(R.string.ui_perenapravlenie_bez_adresa))
                    val nextRaw = target.resolve(location).toString()
                    val next = URI(canonicalUrl(nextRaw, allowHttp))
                    require(!(target.scheme.equals("https", true) && next.scheme.equals("http", true))) {
                        UiText.get(R.string.ui_https_podpiska_ne_mozhet_perenapravlyat_na_http)
                    }
                    target = next
                    redirects++
                    continue
                }
                require(code == 200) {
                    when (code) {
                        401, 403 -> UiText.get(R.string.ui_podpiska_ne_rabotaet_akkaunt_otklyuchen_istek_il, code)
                        404, 410 -> UiText.get(R.string.ui_ssylka_podpiski_otozvana_ili_ne_suschestvuet_htt, code)
                        else -> UiText.get(R.string.ui_server_podpiski_vernul_http, code)
                    }
                }
                require(connection.contentLengthLong <= MAX_BYTES) { UiText.get(R.string.ui_podpiska_bolshe_1_mib) }
                val bytes = connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (out.size() <= MAX_BYTES) {
                        require(System.nanoTime() < deadline) { UiText.get(R.string.ui_zagruzka_podpiski_prevysila_limit_vremeni) }
                        val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - out.size()))
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
                require(bytes.size <= MAX_BYTES) { UiText.get(R.string.ui_podpiska_bolshe_1_mib) }
                val headers = mapOf(
                    "subscription-userinfo" to connection.getHeaderField("Subscription-Userinfo").orEmpty(),
                    "profile-update-interval" to connection.getHeaderField("Profile-Update-Interval").orEmpty(),
                )
                return parseDocument(canonical, bytes.toString(Charsets.UTF_8), headers, allowHttp)
            } catch (error: java.io.IOException) {
                throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_zagruzit_podpisku_proverte_soedinenie_18e6fa))
            } finally {
                connection.disconnect()
            }
        }
    }

    fun parseDocument(url: String, body: String, headers: Map<String, String>, allowHttp: Boolean, now: Long = System.currentTimeMillis()): DnsSubscriptionFetch {
        val canonical = canonicalUrl(url, allowHttp)
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { UiText.get(R.string.ui_podpiska_bolshe_1_mib) }
        val trimmed = body.trim().removePrefix("\uFEFF")
        require(trimmed.isNotEmpty()) { UiText.get(R.string.ui_podpiska_pusta) }
        val rawLines = trimmed.lines().map { it.trim() }
        val title = rawLines.firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim().orEmpty()
        val content = rawLines.filter { it.isNotEmpty() && !it.startsWith("#") }.joinToString("\n")
        require(content.isNotEmpty()) { UiText.get(R.string.ui_podpiska_ne_soderzhit_profiley) }
        val text = if (looksLikeLinks(content)) content else decodeBase64(content)
        val links = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        require(links.size in 1..MAX_PROFILES) { UiText.get(R.string.ui_podpiska_dolzhna_soderzhat_ot_1_do_profiley, MAX_PROFILES) }
        val ids = mutableSetOf<String>()
        val profiles = links.mapIndexed { index, link ->
            val profile = runCatching { LinkParser.parse(link) }.getOrElse { error ->
                throw IllegalArgumentException(UiText.get(R.string.ui_stroka, index + 1, error.message ?: UiText.get(R.string.ui_ne_udalos_razobrat_profil)))
            }
            require(profile.protocol.lowercase() in dnsSchemes) { UiText.get(R.string.ui_stroka_ne_dns_profil, index + 1, profile.protocol) }
            val remote = remoteKey(link, profile, links.size)
            require(ids.add(remote)) { UiText.get(R.string.ui_podpiska_soderzhit_povtoryayuschiesya_profili) }
            val id = "subdns-${hashHex(canonical).take(12)}-${hashHex(remote).take(12)}"
            profile.copy(id = id, name = profile.name.ifBlank { profile.server.host.ifBlank { "DNS ${index + 1}" } })
        }
        val lowerHeaders = headers.mapKeys { it.key.lowercase() }
        val userInfo = parseUserInfo(lowerHeaders["subscription-userinfo"].orEmpty())
        val interval = lowerHeaders["profile-update-interval"]?.trim()?.toIntOrNull()?.coerceIn(1, 168) ?: 12
        val source = DnsSubscription(
            id = subscriptionId(canonical),
            url = canonical,
            name = title.take(64).ifBlank { UiText.get(R.string.ui_podpiska_5a7c7f, maskUrl(canonical)) },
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
        require(clean.isNotEmpty()) { UiText.get(R.string.ui_podpiska_ne_yavlyaetsya_spiskom_profiley_ili_bas) }
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }
            .recoverCatching { Base64.getUrlDecoder().decode(padded) }
            .getOrElse { throw IllegalArgumentException(UiText.get(R.string.ui_podpiska_ne_yavlyaetsya_spiskom_profiley_ili_kor)) }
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
