package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object TorBridges {
    const val PAGE = "https://bridges.torproject.org/bridges/ru?transport=webtunnel"
    const val IGARECK_URL =
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/TOR-BRIDGES/TOR_BRIDGES_WEBTUNNEL.txt"
    const val SCRIPTZTEAM_URL =
        "https://raw.githubusercontent.com/scriptzteam/Tor-Bridges-Collector-v2/refs/heads/main/bridges/webtunnel_72h.txt"

    val REPO_URLS = listOf(IGARECK_URL, SCRIPTZTEAM_URL)

    val AUTO_KINDS = listOf("webtunnel", "snowflake", "obfs4", "meek", "vanilla")
    const val AUTO_PER_KIND = 4
    const val AUTO_TTL_MS = 12L * 60 * 60 * 1000

    private val refreshPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "framecraft-auto-refresh").apply { isDaemon = true }
    }
    @Volatile private var refreshInFlight = false
    @Volatile var autoCacheListener: ((AutoBridgeCache) -> Unit)? = null

    const val AMP_BROKER = "https://snowflake-broker.torproject.net/"
    const val AMP_CACHE = "https://cdn.ampproject.org/"
    val AMP_FRONTS = listOf("www.google.com")

    val KNOWN_TRANSPORTS = setOf("obfs4", "webtunnel", "snowflake", "meek", "meek_lite", "dnstt")

    data class Bridge(
        val raw: String,
        val transport: String,
        val host: String,
        val port: Int,
        val url: String,
        val fronts: List<String>,
        val fingerprint: String = "",
        val args: Map<String, String> = emptyMap(),
        val isVanilla: Boolean = false,
    ) {
        val isWebtunnel: Boolean get() = transport == "webtunnel"
    }

    data class Ping(val bridge: Bridge, val ms: Long?, val detail: String)

    fun parse(line: String): Bridge? {
        val parts = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val firstIsAddress = parts[0].contains('.') || parts[0].startsWith("[")
        val transport = if (firstIsAddress) "" else parts[0]
        val address = if (firstIsAddress) parts[0] else parts[1]
        val hostPort = splitAddress(address) ?: return null
        val args = parts.mapNotNull { tok ->
            val eq = tok.indexOf('=')
            if (eq <= 0) null else tok.substring(0, eq) to tok.substring(eq + 1)
        }.toMap()
        return Bridge(
            raw = line.trim(),
            transport = transport,
            host = hostPort.first,
            port = hostPort.second,
            url = piece(line, "url"),
            fronts = piece(line, "fronts").split(',').filter { it.isNotBlank() } +
                listOfNotNull(piece(line, "front").takeIf { it.isNotBlank() }),
            fingerprint = parts.firstOrNull { it.matches(Regex("[0-9A-Fa-f]{40}")) }.orEmpty(),
            args = args,
            isVanilla = firstIsAddress,
        )
    }

    fun kindOf(line: String): String? {
        val parts = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val first = parts[0]
        val firstIsAddress = first.contains('.') || first.startsWith("[")
        if (firstIsAddress) {
            val fp = parts[1]
            return if (fp.contains('=') || fp.matches(Regex("[0-9A-Fa-f]{40}"))) "vanilla" else null
        }
        val t = when (first.lowercase()) {
            "meek_lite", "meek-client" -> "meek"
            else -> first.lowercase()
        }
        return t.takeIf { it in KNOWN_TRANSPORTS }
    }

    fun target(b: Bridge): Pair<String, Int> {
        if (b.isWebtunnel && b.url.isNotBlank()) {
            val u = runCatching { URI(b.url) }.getOrNull()
            val h = u?.host
            if (!h.isNullOrBlank()) return h to if (u.port > 0) u.port else 443
        }
        return b.host to b.port
    }

    fun test(lines: List<String>, timeoutMs: Int = 2500): List<Ping> {
        val parsed = lines.mapNotNull { parse(it) }
        if (parsed.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(parsed.size, 8))
        try {
            val tasks = parsed.map { b ->
                pool.submit(java.util.concurrent.Callable {
                    val (host, port) = target(b)
                    val started = System.nanoTime()
                    val detail = try {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(host, port), timeoutMs)
                            s.soTimeout = timeoutMs
                            "ok"
                        }
                    } catch (e: Exception) {
                        e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                    }
                    val ms = if (detail == "ok") (System.nanoTime() - started) / 1_000_000 else null
                    Ping(b, ms, if (detail == "ok") "$host:$port" else "$host:$port $detail")
                })
            }
            return tasks.mapNotNull { it.get(timeoutMs + 4000L, TimeUnit.MILLISECONDS) }
                .sortedWith(compareBy<Ping> { it.ms ?: Long.MAX_VALUE })
        } finally {
            pool.shutdownNow()
        }
    }

    fun applyIat(lines: List<String>, mode: Int): List<String> =
        lines.map { line ->
            if (kindOf(line) != "obfs4") return@map line
            val clean = line.trim().replace(Regex("\\s+iat-mode=\\d+"), "")
            "$clean iat-mode=${mode.coerceIn(0, 2)}"
        }

    fun bridgeLines(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { kindOf(it) != null }.toList()

    fun webtunnelLines(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { it.startsWith("webtunnel ") }.toList().toList()

    fun parsePage(html: String): List<String> {
        val at = html.indexOf("id=\"bridgelines\"")
        if (at < 0) return emptyList()
        val open = html.indexOf('>', at)
        if (open < 0) return emptyList()
        val close = html.indexOf("</div>", open)
        if (close < 0) return emptyList()
        return stripTags(html.substring(open + 1, close))
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun fetchPage(timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
        val conn = java.net.URL(PAGE).openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Language", "ru,en;q=0.8")
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        val html = try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
        parsePage(html).filter { kindOf(it) != null }
    }

    data class AutoFetch(val bridges: List<String>, val source: String)

    private data class SourceEntry(val origin: String, val lines: List<String>)

    fun organize(lines: Iterable<String>): List<String> {
        val grouped = LinkedHashMap<String, MutableMap<String, String>>()
        for (raw in lines) {
            val line = raw.trim()
            val kind = kindOf(line) ?: continue
            if (kind !in AUTO_KINDS) continue
            val b = parse(line) ?: continue
            val bucket = grouped.getOrPut(kind) { LinkedHashMap() }
            if (bucket.size >= AUTO_PER_KIND) continue
            val key = b.fingerprint.takeIf { it.isNotBlank() }
                ?: listOf(b.host, b.port.toString(), b.url, b.fronts.sorted().joinToString(",")).joinToString("|")
            bucket.putIfAbsent("$kind|$key", line)
        }
        return AUTO_KINDS.flatMap { kind -> grouped[kind]?.values.orEmpty() }
    }

    fun sourceLabel(source: String): String {
        val parts = source.lowercase().split('+').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return UiText.get(R.string.ui_avto_d3ce1b)
        val labels = LinkedHashSet<String>()
        for (part in parts) {
            labels += when (part) {
                "moat", "defaults" -> "Moat"
                "repo", "igareck", "scriptzteam" -> UiText.get(R.string.ui_repo)
                "custom" -> UiText.get(R.string.ui_svoi)
                "page" -> UiText.get(R.string.ui_sayt)
                "webview" -> UiText.get(R.string.ui_brauzer_2939d0)
                "auto" -> UiText.get(R.string.ui_avto_d3ce1b)
                "fallback" -> UiText.get(R.string.ui_rezerv_2215bd)
                "builtin" -> UiText.get(R.string.ui_vstroennye)
                else -> part
            }
        }
        return labels.joinToString(" + ")
    }

    fun fetchAuto(
        ctx: Context,
        allowMeek: Boolean = true,
        timeoutMs: Int = 6_000,
        customRepos: List<String> = emptyList(),
    ): Result<AutoFetch> = runCatching {
        val app = ctx.applicationContext
        val tasks: List<Callable<SourceEntry>> = buildList {
            add(Callable {
                val groups = Moat.fetchSettings(app, allowMeek, timeoutMs).getOrNull()
                if (groups != null) {
                    BuiltinBridges.updateFromGroups(app, groups)
                    SourceEntry("moat", groups.values.flatten())
                } else {
                    SourceEntry("moat", emptyList())
                }
            })
            for (url in REPO_URLS) {
                add(Callable {
                    SourceEntry("repo", fetchWebtunnel(url, timeoutMs).getOrDefault(emptyList()))
                })
            }
            for (url in customRepos.map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()) {
                add(Callable {
                    SourceEntry("custom", fetchBridgeText(url, timeoutMs).getOrDefault(emptyList()))
                })
            }
            add(Callable {
                SourceEntry("page", fetchPage(timeoutMs).getOrDefault(emptyList()))
            })
        }
        val pool = Executors.newFixedThreadPool(tasks.size) { r ->
            Thread(r, "framecraft-bridges").apply { isDaemon = true }
        }
        try {
            val futures = tasks.map { pool.submit(it) }
            val waitMs = if (allowMeek) 20_000L else 9_000L
            val merged = mutableListOf<String>()
            val origins = LinkedHashSet<String>()
            for (future in futures) {
                val entry = runCatching { future.get(waitMs, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                if (entry.lines.isNotEmpty()) {
                    origins += entry.origin
                    merged += entry.lines
                }
            }
            val lines = organize(merged)
            if (lines.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_istochniki_mostov_ne_otvetili))
            AutoFetch(lines, origins.joinToString("+"))
        } finally {
            pool.shutdownNow()
        }
    }

    fun refreshAutoAsync(ctx: Context, cfg: AppConfig) {
        val cache = cfg.autoBridges
        val fresh = cache.bridges.isNotEmpty() &&
            System.currentTimeMillis() - cache.fetchedAtMs < AUTO_TTL_MS
        if (fresh || refreshInFlight) return
        refreshInFlight = true
        val app = ctx.applicationContext
        refreshPool.execute {
            try {
                val res = fetchAuto(app, allowMeek = false, customRepos = cfg.settings.torAutoRepos)
                res.onSuccess { fetched ->
                    val saved = AutoBridgeCache(
                        bridges = fetched.bridges,
                        fetchedAtMs = System.currentTimeMillis(),
                        source = fetched.source,
                        lastTestedAtMs = System.currentTimeMillis(),
                        lastAliveCount = fetched.bridges.size,
                    )
                    val listener = autoCacheListener
                    if (listener != null) listener(saved) else FrameCraftStore(app).saveAutoCache(saved)
                    CoreController.log(
                        UiText.get(R.string.ui_tor_avto_naydeno_mostov, fetched.bridges.size, sourceLabel(fetched.source)),
                    )
                }
                res.onFailure { e ->
                    if (cache.bridges.isEmpty()) {
                        CoreController.log(UiText.get(R.string.ui_tor_avto_fonovaya_zagruzka_mostov_ne_udalas, e.message ?: UiText.get(R.string.ui_oshibka_de6012)))
                    }
                }
            } finally {
                refreshInFlight = false
            }
        }
    }

    fun fetchWebtunnel(url: String, timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
        val text = fetchText(url, timeoutMs)
        webtunnelLines(text)
    }

    fun fetchBridgeText(url: String, timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
        val text = fetchText(url, timeoutMs)
        bridgeLines(text).ifEmpty { webtunnelLines(text) }
    }

    private fun fetchText(url: String, timeoutMs: Int): String {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        return try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
    }

    fun ampRebuild(line: String, index: Int): String {
        val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .filterNot { it.startsWith("url=") || it.startsWith("fronts=") || it.startsWith("front=") }
        val tail = if (tokens.firstOrNull() == "snowflake") tokens.drop(2) else tokens.drop(1)
        return buildList {
            add("snowflake")
            add("192.0.2.${5 + index}:80")
            addAll(tail)
            add("url=$AMP_BROKER")
            add("fronts=${AMP_FRONTS.joinToString(",")}")
        }.joinToString(" ")
    }

    private fun splitAddress(address: String): Pair<String, Int>? {
        val v6 = address.startsWith("[")
        val host: String
        val portText: String
        if (v6) {
            val end = address.indexOf(']')
            if (end < 0) return null
            host = address.substring(1, end)
            portText = address.substring(end + 1).removePrefix(":")
        } else {
            val idx = address.lastIndexOf(':')
            if (idx <= 0) return null
            host = address.substring(0, idx)
            portText = address.substring(idx + 1)
        }
        val port = portText.toIntOrNull() ?: return null
        return host to port
    }

    private fun piece(line: String, name: String): String =
        line.split(Regex("\\s+"))
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=') ?: ""

    private fun stripTags(s: String): String =
        s.replace(Regex("<[^>]*>"), "\n")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")

    const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"
}
