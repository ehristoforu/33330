package dev.framecraft.app.base

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object BaseCatalog {
    const val CACHE_FILE = "base_catalog.list"
    private const val MAX_ENTRIES = 1000
    const val RAW_URL =
        "https://raw.githubusercontent.com/romanvht/ByeByeDPI/master/app/src/main/assets/proxytest_strategies.list"
    const val MIRROR_URL =
        "https://cdn.jsdelivr.net/gh/romanvht/ByeByeDPI@master/app/src/main/assets/proxytest_strategies.list"
    val mirrors = listOf(RAW_URL, MIRROR_URL)

    fun parseList(text: String): List<BaseStrategy> = runCatching { parseListUnsafe(text) }.getOrDefault(emptyList())

    private fun parseListUnsafe(text: String): List<BaseStrategy> {
        if (text.contains("[[strategy]]")) {
            return BaseStrategies.parseToml(text).take(MAX_ENTRIES)
        }
        val seen = HashSet<String>()
        val out = ArrayList<BaseStrategy>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            if (!seen.add(line)) return@forEach
            val args = BaseStrategies.splitArgs(line)
            if (args.isEmpty()) return@forEach
            val n = out.size + 1
            out += BaseStrategy(
                id = "bbd-$n",
                name = "Стратегия #$n",
                description = line.take(120),
                tags = listOf("catalog"),
                protocol = "any",
                sni = "www.google.com",
                weight = 0,
                args = args,
            )
            if (out.size >= MAX_ENTRIES) return@forEach
        }
        return out.take(MAX_ENTRIES)
    }

    fun cachedText(context: Context): String? =
        runCatching { File(context.filesDir, CACHE_FILE).takeIf { it.isFile }?.readText() }.getOrNull()

    fun cached(context: Context): List<BaseStrategy> =
        cachedText(context)?.let { parseList(it) }.orEmpty()

    fun fetch(
        context: Context,
        urls: List<String> = mirrors,
        timeoutMs: Int = 7000,
    ): Result<List<BaseStrategy>> {
        val timeout = timeoutMs.coerceIn(1000, 20000).toLong()
        val client = OkHttpClient.Builder()
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        var last: Throwable? = null
        for (url in urls) {
            val attempt = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "FrameCraft/BaseCatalog")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body?.string().orEmpty()
                    val parsed = parseList(body)
                    if (parsed.isEmpty()) throw IOException("пустой каталог")
                    runCatching { File(context.filesDir, CACHE_FILE).writeText(body) }
                    parsed
                }
            }
            attempt.onSuccess { return Result.success(it) }
            last = attempt.exceptionOrNull()
        }
        return Result.failure(last ?: IOException("каталог недоступен"))
    }
}
