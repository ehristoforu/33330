package dev.unitt.app.tor

import android.content.Context
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Мосты Tor: разбор строк, быстрая проверка доступности и авто-получение
 * через Moat (как в Orbot) с запасным вариантом — страница BridgeDB.
 */
object TorBridges {
    const val PAGE = "https://bridges.torproject.org/bridges/ru?transport=webtunnel"

    // Источники авто-мостов. Moat — официальный, два остальных — публичные
    // webtunnel-списки, которые обновляют их авторы.
    const val SRC_MOAT = "moat"
    const val SRC_IGARECK = "igareck"
    const val SRC_SCRIPTZTEAM = "scriptzteam"
    const val IGARECK_URL =
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/TOR-BRIDGES/TOR_BRIDGES_WEBTUNNEL.txt"
    const val SCRIPTZTEAM_URL =
        "https://raw.githubusercontent.com/scriptzteam/Tor-Bridges-Collector-v2/refs/heads/main/bridges/webtunnel_72h.txt"

    val AUTO_SOURCES = listOf(
        SRC_MOAT to "Moat",
        SRC_IGARECK to "VPN-configs",
        SRC_SCRIPTZTEAM to "Collector",
    )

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

    /**
     * Тип моста: известный транспорт, "vanilla" (адрес без плагина) или null.
     * Неизвестный префикс не считается снежинкой — его просто пропускаем.
     */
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

    /** Цель проверки: у webtunnel реальный фронт — домен из url, а не адрес в строке. */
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

    /** Мосты любого поддержанного типа (obfs4, webtunnel, snowflake, meek, vanilla). */
    fun bridgeLines(text: String): List<String> =
        text.lineSequence().map { it.trim() }.filter { kindOf(it) != null }.toList()

    /** Строки webtunnel из произвольного текста (совместимость). */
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

    /**
     * Авто: сначала Moat (как Orbot), затем страница BridgeDB. Все кандидаты
     * проверяются TCP-пингом, в кэш попадают только отвечающие, по возрастанию
     * задержки. Одна выдача — сразу несколько мостов.
     */
    fun fetchAuto(
        ctx: Context,
        count: Int = 4,
        testBeforeUse: Boolean = true,
        source: String = SRC_MOAT,
    ): Result<AutoFetch> = runCatching {
        val candidates = LinkedHashSet<String>()
        var origin = source
        when (source) {
            SRC_IGARECK -> fetchWebtunnel(IGARECK_URL).onSuccess {
                if (it.isNotEmpty()) { candidates += it; origin = SRC_IGARECK }
            }
            SRC_SCRIPTZTEAM -> fetchWebtunnel(SCRIPTZTEAM_URL).onSuccess {
                if (it.isNotEmpty()) { candidates += it; origin = SRC_SCRIPTZTEAM }
            }
        }
        if (candidates.isEmpty()) {
            Moat.fetch(ctx).onSuccess { if (it.isNotEmpty()) { candidates += it; origin = "moat" } }
        }
        if (candidates.isEmpty()) {
            fetchPage().onSuccess { if (it.isNotEmpty()) { candidates += it; origin = "page" } }
        }
        if (candidates.isEmpty()) throw IllegalStateException("источник мостов не ответил")

        val lines = candidates.toList()
        if (!testBeforeUse) return@runCatching AutoFetch(lines.take(count), origin)

        val alive = test(lines, 2500).filter { it.ms != null }.take(count)
        if (alive.isEmpty()) {
            throw IllegalStateException(
                "получено ${lines.size} мостов, но ни один не отвечает на ${targetOf(lines.first())}",
            )
        }
        AutoFetch(alive.map { it.bridge.raw }, origin)
    }

    /** Скачивает webtunnel-список из raw-файла и оставляет только мосты. */
    fun fetchWebtunnel(url: String, timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
        val text = fetchText(url, timeoutMs)
        webtunnelLines(text)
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

    /**
     * Пересобирает snowflake-мост под AMP-кэш, как Orbot: транспорт snowflake,
     * адрес-заглушка 192.0.2.(5+i):80, url=AMP_BROKER, fronts=www.google.com.
     * Остальные параметры (fingerprint, cert, iat-mode, ice, utls) сохраняются.
     */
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

    private fun targetOf(line: String): String =
        parse(line)?.let { b -> target(b).let { (h, p) -> "$h:$p" } } ?: line.take(32)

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
