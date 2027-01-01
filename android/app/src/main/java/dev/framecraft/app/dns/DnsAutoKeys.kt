package dev.framecraft.app.dns
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.DnsAutoCache
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.tunnel.CoreController
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object DnsAutoKeys {
    private const val COLLECTOR =
        "https://raw.githubusercontent.com/10Dream/VpnClashFaCollector/refs/heads/main/sub/all/"
    const val SLIPNET_URL =
        "https://raw.githubusercontent.com/shervinofpersia/SlipNet/refs/heads/main/%E2%98%ACSH%CE%9EN%E2%84%A2.txt"

    data class Source(val url: String, val label: String)

    val SOURCES = listOf(
        Source(SLIPNET_URL, "SlipNet"),
        Source(COLLECTOR + "cottendns.txt", "CottenDNS"),
        Source(COLLECTOR + "slipnet_mixed.txt", "SlipNet mix"),
        Source(COLLECTOR + "slipnet.txt", "SlipNet plain"),
        Source(COLLECTOR + "stormdns.txt", "StormDNS"),
        Source(COLLECTOR + "masterdns.txt", "MasterDNS"),
        Source(COLLECTOR + "dns.txt", "DNS"),
        Source(COLLECTOR + "slipnet_base64.txt", "SlipNet b64"),
        Source(COLLECTOR + "cottendns_base64.txt", "CottenDNS b64"),
        Source(COLLECTOR + "masterdns_base64.txt", "MasterDNS b64"),
        Source(COLLECTOR + "dns_base64.txt", "DNS b64"),
        Source(COLLECTOR + "slipnet_mixed_base64.txt", "SlipNet mix b64"),
        Source(COLLECTOR + "stormdns_base64.txt", "StormDNS b64"),
    )

    const val AUTO_TTL_MS = 30L * 60 * 1000
    const val MAX_KEYS = 160
    private const val UA = "FrameCraft/1.0"

    private val refreshPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "framecraft-dns-auto-refresh").apply { isDaemon = true }
    }
    @Volatile private var refreshInFlight = false
    @Volatile var cacheListener: ((DnsAutoCache) -> Unit)? = null

    data class Parsed(
        val keys: List<String>,
        val profiles: List<Profile>,
        val skippedLocked: Int,
        val invalid: Int,
    )

    data class AutoFetch(
        val keys: List<String>,
        val source: String,
        val skippedLocked: Int,
        val invalid: Int,
    )

    private val linkRegex = Regex(
        "(?:slipnet-enc|slipnet|dnstt|dnst|vaydns|slipstream|masterdns|stormdns|cottendns|soar|whitedns|dns)://[^\\s<>\"'`]+",
        RegexOption.IGNORE_CASE,
    )

    fun extractLinks(text: String): List<String> {
        val expanded = expandText(text)
        return linkRegex.findAll(expanded)
            .map { cleanLink(it.value) }
            .filter { it.contains("://") && !it.endsWith("://") }
            .toList()
    }

    private fun cleanLink(raw: String): String =
        raw.trim().trimEnd('.', ',', ';', ')', ']', '}', '`', '"', '\'')

    private fun expandText(text: String): String {
        if (text.contains("://")) return text
        val clean = text.filterNot { it.isWhitespace() }
        if (clean.length < 16) return text
        val decoded = decodeBase64(clean) ?: return text
        val body = runCatching { String(decoded, Charsets.UTF_8) }.getOrNull() ?: return text
        if (!body.contains("://")) return text
        val printable = body.all { it == '\n' || it == '\r' || it == '\t' || !it.isISOControl() }
        return if (printable) body else text
    }

    private fun decodeBase64(clean: String): ByteArray? {
        val body = clean.trimEnd('=')
        if (body.isEmpty()) return null
        val padded = when (body.length % 4) {
            0 -> body
            2 -> "$body=="
            3 -> "$body="
            else -> return null
        }
        return runCatching { Base64.getUrlDecoder().decode(padded) }
            .recoverCatching { Base64.getDecoder().decode(padded) }
            .getOrNull()
    }

    fun parseText(text: String): Parsed = parseText(text, SlipnetCrypto.configuredKey())

    internal fun parseText(text: String, slipnetKey: ByteArray?): Parsed =
        parseLinks(extractLinks(text), slipnetKey)

    fun parseLinks(rawLinks: List<String>): Parsed = parseLinks(rawLinks, SlipnetCrypto.configuredKey())

    internal fun parseLinks(rawLinks: List<String>, slipnetKey: ByteArray?): Parsed {
        val unique = rawLinks.map { cleanLink(it) }
            .filter { it.contains("://") && !it.endsWith("://") }
            .distinct()
        val entries = mutableListOf<Pair<String, Profile>>()
        val identities = mutableSetOf<String>()
        var skippedLocked = 0
        var invalid = 0
        for (link in unique) {
            val encrypted = link.startsWith("slipnet-enc://", ignoreCase = true)
            if (encrypted && slipnetKey == null) {
                skippedLocked++
                continue
            }
            val parsed = try {
                LinkParser.parse(link, slipnetKey)
            } catch (e: SlipnetCrypto.DecryptException) {
                if (encrypted) skippedLocked++ else invalid++
                continue
            } catch (e: Throwable) {
                invalid++
                continue
            }
            val usable = runCatching {
                NativeCarrierRegistry.isDnsProtocol(parsed.protocol) && ProfileCompat.blockers(parsed).isEmpty()
            }.getOrDefault(false)
            if (!usable) {
                invalid++
                continue
            }
            val identity = parsed.protocol + "|" + parsed.carrierConfig
            if (!identities.add(identity)) continue
            if (entries.size >= MAX_KEYS) break
            entries += link to parsed.copy(
                id = stableId(link),
                name = parsed.name.ifBlank { "${parsed.protocol} / ${parsed.server.host}" },
            )
        }
        val ordered = entries.sortedBy { priority(it.second) }
        return Parsed(
            keys = ordered.map { it.first },
            profiles = ordered.map { it.second },
            skippedLocked = skippedLocked,
            invalid = invalid,
        )
    }


    private fun priority(profile: Profile): Int {
        if (!profile.protocol.equals("slipnet", ignoreCase = true)) return 2
        val cfg = runCatching { org.json.JSONObject(profile.carrierConfig) }.getOrNull() ?: return 1
        val backend = cfg.optJSONObject("backend")?.optString("type").orEmpty().lowercase()
        return if (backend == "ssh") 1 else 0
    }

    fun profiles(keys: List<String>): List<Profile> =
        if (keys.isEmpty()) emptyList() else parseLinks(keys).profiles

    private fun stableId(link: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(link.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return "dnsauto-$hex"
    }

    private fun fetchText(url: String, timeoutMs: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "text/plain, */*")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private data class FetchedSource(val label: String, val text: String)

    fun sourceForCustom(url: String, index: Int): Source {
        val host = runCatching { URL(url).host }.getOrNull()?.removePrefix("www.").orEmpty()
        return Source(url, host.ifBlank { UiText.get(R.string.ui_svoy_repozitoriy, index + 1) })
    }

    fun fetchAuto(
        ctx: Context,
        timeoutMs: Int = 6_000,
        customUrls: List<String> = emptyList(),
    ): Result<AutoFetch> = runCatching {
        val app = ctx.applicationContext
        val custom = customUrls.map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .mapIndexed { index, url -> sourceForCustom(url, index) }
        val sources = SOURCES + custom
        val tasks: List<Callable<FetchedSource?>> = sources.map { source ->
            Callable<FetchedSource?> {
                runCatching { FetchedSource(source.label, fetchText(source.url, timeoutMs)) }.getOrNull()
            }
        }
        val pool = Executors.newFixedThreadPool(minOf(tasks.size, 8)) { r ->
            Thread(r, "framecraft-dns-auto").apply { isDaemon = true }
        }
        try {
            val waitMs = timeoutMs * 2L + 2_000L
            val fetched = tasks.map { pool.submit(it) }
                .mapNotNull { runCatching { it.get(waitMs, TimeUnit.MILLISECONDS) }.getOrNull() }
            if (fetched.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_istochniki_dns_klyuchey_ne_otvetili))
            val texts = fetched.filter { it.text.isNotBlank() }
            val links = texts.flatMap { extractLinks(it.text) }
            val parsed = parseLinks(links)
            val contributors = texts.filter { extractLinks(it.text).isNotEmpty() }
                .map { it.label }
                .distinct()
            if (parsed.keys.isEmpty() && parsed.skippedLocked == 0) {
                throw IllegalStateException(UiText.get(R.string.ui_dns_klyuchi_ne_naydeny))
            }
            AutoFetch(
                keys = parsed.keys,
                source = contributors.joinToString("+"),
                skippedLocked = parsed.skippedLocked,
                invalid = parsed.invalid,
            )
        } finally {
            pool.shutdownNow()
        }
    }

    fun cacheFrom(fetched: AutoFetch, now: Long = System.currentTimeMillis()): DnsAutoCache =
        DnsAutoCache(
            keys = fetched.keys,
            fetchedAtMs = now,
            source = fetched.source,
            lastTestedAtMs = 0L,
            lastAliveCount = 0,
            skippedLocked = fetched.skippedLocked,
        )

    fun sourceLabel(source: String): String {
        val parts = source.split('+').map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.isEmpty()) UiText.get(R.string.ui_internet_eeeb1b) else parts.joinToString(" · ")
    }

    fun protocolSummary(profiles: List<Profile>): String =
        profiles.groupingBy { it.protocol }.eachCount()
            .entries.sortedByDescending { it.value }
            .joinToString(" · ") { "${it.key} ${it.value}" }

    fun refreshAutoAsync(ctx: Context, cfg: AppConfig) {
        val cache = cfg.autoDns
        val age = System.currentTimeMillis() - cache.fetchedAtMs
        val fresh = cache.keys.isNotEmpty() && cache.fetchedAtMs > 0 && age >= 0 && age <= AUTO_TTL_MS
        if (fresh || refreshInFlight) return
        refreshInFlight = true
        val app = ctx.applicationContext
        refreshPool.execute {
            try {
                fetchAuto(app, customUrls = cfg.settings.dnsAutoRepos).onSuccess { fetched ->
                    val saved = cacheFrom(fetched)
                    val listener = cacheListener
                    if (listener != null) listener(saved) else FrameCraftStore(app).saveDnsAutoCache(saved)
                    CoreController.log(
                        UiText.get(R.string.ui_dns_avto_klyuchey_948a5a, saved.keys.size) +
                            if (saved.skippedLocked > 0) {
                                if (SlipnetCrypto.isConfigured()) UiText.get(R.string.ui_slipnet_enc_ne_rasshifrovano, saved.skippedLocked)
                                else UiText.get(R.string.ui_slipnet_enc_propuscheno_net_klyucha, saved.skippedLocked)
                            } else "",
                    )
                }.onFailure { e ->
                    if (cache.keys.isEmpty()) {
                        CoreController.log(UiText.get(R.string.ui_dns_avto_fonovaya_zagruzka_ne_udalas, e.message ?: UiText.get(R.string.ui_oshibka_de6012)))
                    }
                }
            } finally {
                refreshInFlight = false
            }
        }
    }
}
