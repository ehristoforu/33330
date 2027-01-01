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

internal fun torFetchPage(timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
    val conn = java.net.URL(TorBridges.PAGE).openConnection() as java.net.HttpURLConnection
    conn.setRequestProperty("User-Agent", TorBridges.UA)
    conn.setRequestProperty("Accept-Language", "ru,en;q=0.8")
    conn.connectTimeout = timeoutMs
    conn.readTimeout = timeoutMs
    val html = try {
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
        conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
    } finally {
        conn.disconnect()
    }
    TorBridges.parsePage(html).filter { TorBridges.kindOf(it) != null }
}

internal data class SourceEntry(val origin: String, val lines: List<String>)

internal fun torOrganize(lines: Iterable<String>): List<String> {
    val grouped = LinkedHashMap<String, MutableMap<String, String>>()
    for (raw in lines) {
        val line = raw.trim()
        val kind = TorBridges.kindOf(line) ?: continue
        if (kind !in TorBridges.AUTO_KINDS) continue
        val b = TorBridges.parse(line) ?: continue
        val bucket = grouped.getOrPut(kind) { LinkedHashMap() }
        if (bucket.size >= TorBridges.AUTO_PER_KIND) continue
        val key = b.fingerprint.takeIf { it.isNotBlank() }
            ?: listOf(b.host, b.port.toString(), b.url, b.fronts.sorted().joinToString(",")).joinToString("|")
        bucket.putIfAbsent("$kind|$key", line)
    }
    return TorBridges.AUTO_KINDS.flatMap { kind -> grouped[kind]?.values.orEmpty() }
}

internal fun torSourceLabel(source: String): String {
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

internal fun torFetchAuto(
    ctx: Context,
    allowMeek: Boolean = true,
    timeoutMs: Int = 6_000,
    customRepos: List<String> = emptyList(),
): Result<TorBridges.AutoFetch> = runCatching {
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
        for (url in TorBridges.REPO_URLS) {
            add(Callable {
                SourceEntry("repo", torFetchWebtunnel(url, timeoutMs).getOrDefault(emptyList()))
            })
        }
        for (url in customRepos.map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()) {
            add(Callable {
                SourceEntry("custom", torFetchBridgeText(url, timeoutMs).getOrDefault(emptyList()))
            })
        }
        add(Callable {
            SourceEntry("page", torFetchPage(timeoutMs).getOrDefault(emptyList()))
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
        val lines = torOrganize(merged)
        if (lines.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_istochniki_mostov_ne_otvetili))
        TorBridges.AutoFetch(lines, origins.joinToString("+"))
    } finally {
        pool.shutdownNow()
    }
}

internal fun torFetchWebtunnel(url: String, timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
    val text = torFetchText(url, timeoutMs)
    TorBridges.webtunnelLines(text)
}

internal fun torFetchBridgeText(url: String, timeoutMs: Int = 15_000): Result<List<String>> = runCatching {
    val text = torFetchText(url, timeoutMs)
    TorBridges.bridgeLines(text).ifEmpty { TorBridges.webtunnelLines(text) }
}

private fun torFetchText(url: String, timeoutMs: Int): String {
    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    conn.setRequestProperty("User-Agent", TorBridges.UA)
    conn.connectTimeout = timeoutMs
    conn.readTimeout = timeoutMs
    return try {
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
        conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
    } finally {
        conn.disconnect()
    }
}

internal fun torAmpRebuild(line: String, index: Int): String {
    val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        .filterNot { it.startsWith("url=") || it.startsWith("fronts=") || it.startsWith("front=") }
    val tail = if (tokens.firstOrNull() == "snowflake") tokens.drop(2) else tokens.drop(1)
    return buildList {
        add("snowflake")
        add("192.0.2.${5 + index}:80")
        addAll(tail)
        add("url=${TorBridges.AMP_BROKER}")
        add("fronts=${TorBridges.AMP_FRONTS.joinToString(",")}")
    }.joinToString(" ")
}
