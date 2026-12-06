package dev.unitt.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Результат проверки туннеля после подключения. */
data class ProbeState(
    val running: Boolean = false,
    val internet: Boolean? = null,
    val pingMs: Long? = null,
    val exitIp: String = "",
    val exitCountry: String = "",
    val downMbps: Double? = null,
    val upMbps: Double? = null,
    val bestTestServer: String = "",
    val error: String = "",
    val updatedAtMs: Long = 0L,
) {
    val hasResult: Boolean get() = internet != null || exitIp.isNotBlank() || pingMs != null
}

/**
 * Пробы после подключения. В raw/wg-режиме цифры приходят из Go-ядра
 * строками PROBE|, в Tor-режиме — HTTP через локальный SOCKS Tor.
 */
object ProbeRunner {
    private val _state = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = _state

    private val testServers = listOf(
        "cloudflare" to "https://cp.cloudflare.com/generate_204",
        "cachefly" to "http://cachefly.cachefly.net/100k.txt",
        "thinkbroadband" to "http://ipv4.download.thinkbroadband.com/5MB.zip",
    )

    /** Возвращает true, если строка относилась к probe (её можно не логировать как ошибку). */
    fun onCoreLine(line: String): Boolean {
        if (!line.startsWith("PROBE|")) return false
        when {
            line.startsWith("PROBE|result|") -> {
                val f = fields(line.removePrefix("PROBE|result|"))
                _state.value = _state.value.copy(
                    running = false,
                    internet = f["inet"] == "ok",
                    pingMs = f["ping"]?.toLongOrNull(),
                    exitIp = f["ip"].orEmpty(),
                    exitCountry = f["country"].orEmpty().uppercase(),
                    updatedAtMs = System.currentTimeMillis(),
                    error = "",
                )
            }
            line.startsWith("PROBE|speed|") -> {
                val f = fields(line.removePrefix("PROBE|speed|"))
                _state.value = _state.value.copy(
                    running = false,
                    downMbps = f["down"]?.toDoubleOrNull(),
                    upMbps = f["up"]?.toDoubleOrNull(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            line.startsWith("PROBE|error|") -> {
                _state.value = _state.value.copy(
                    running = false,
                    error = line.removePrefix("PROBE|error|").trim(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
        }
        return true
    }

    fun markRunning() {
        _state.value = ProbeState(running = true)
    }

    fun reset() {
        _state.value = ProbeState()
    }

    /** Tor-путь: все запросы идут через локальный SOCKS Tor. */
    fun runTor(socksPort: Int) {
        if (socksPort <= 0 || _state.value.running) return
        _state.value = ProbeState(running = true)
        Thread({
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort)))
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
            try {
                val probe = Request.Builder().url("http://cp.cloudflare.com/generate_204").build()
                val start = System.currentTimeMillis()
                client.newCall(probe).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    resp.body?.bytes()
                }
                val ping = System.currentTimeMillis() - start

                val best = testServers.minByOrNull { s ->
                    runCatching { latency(client, s.second) }.getOrDefault(Long.MAX_VALUE)
                }
                val trace = httpGet(client, "https://www.cloudflare.com/cdn-cgi/trace")
                val f = fields(trace.replace('\n', '|'))
                _state.value = _state.value.copy(
                    running = true,
                    internet = true,
                    pingMs = ping,
                    exitIp = f["ip"].orEmpty(),
                    exitCountry = f["loc"].orEmpty().uppercase(),
                    bestTestServer = best?.first.orEmpty(),
                    updatedAtMs = System.currentTimeMillis(),
                )

                val speedStart = System.currentTimeMillis()
                val bytes = download(client, "https://speed.cloudflare.com/__down?bytes=2000000", 4L shl 20)
                val sec = (System.currentTimeMillis() - speedStart).coerceAtLeast(1) / 1000.0
                _state.value = _state.value.copy(
                    running = false,
                    downMbps = if (bytes > 0) bytes * 8 / sec / 1e6 else null,
                    updatedAtMs = System.currentTimeMillis(),
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    running = false,
                    error = e.message ?: "probe failed",
                    updatedAtMs = System.currentTimeMillis(),
                )
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }, "unitt-probe-tor").apply { isDaemon = true }.start()
    }

    private fun latency(client: OkHttpClient, url: String): Long {
        val req = Request.Builder().url(url).build()
        val t = System.currentTimeMillis()
        client.newCall(req).execute().use { it.body?.bytes() }
        return System.currentTimeMillis() - t
    }

    private fun httpGet(client: OkHttpClient, url: String): String {
        val req = Request.Builder().url(url).build()
        return client.newCall(req).execute().use { it.body?.string().orEmpty() }
    }

    private fun download(client: OkHttpClient, url: String, limit: Long): Long {
        val req = Request.Builder().url(url).build()
        var total = 0L
        val started = System.currentTimeMillis()
        client.newCall(req).execute().use { resp ->
            val body = resp.body ?: return 0L
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                while (total < limit) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (System.currentTimeMillis() - started > 25_000) break
                }
            }
        }
        return total
    }

    private fun fields(s: String): Map<String, String> =
        s.split('|', '&')
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
            }
            .toMap()
}
