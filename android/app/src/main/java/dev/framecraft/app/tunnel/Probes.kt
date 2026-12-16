package dev.framecraft.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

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

object ProbeRunner {
    private val _state = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = _state

    private val testServers = listOf(
        "cloudflare" to "https://cp.cloudflare.com/generate_204",
        "cachefly" to "http://cachefly.cachefly.net/100k.txt",
        "thinkbroadband" to "http://ipv4.download.thinkbroadband.com/5MB.zip",
    )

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

    private val probeAttempt = java.util.concurrent.atomic.AtomicInteger(0)

    fun runTor(socksPort: Int, socksUser: String = "", socksPass: String = "") {
        if (socksPort <= 0) {
            _state.value = ProbeState(
                running = false,
                error = "Tor ещё не подключён",
                updatedAtMs = System.currentTimeMillis(),
            )
            return
        }
        java.net.Authenticator.setDefault(object : java.net.Authenticator() {
            override fun getPasswordAuthentication(): java.net.PasswordAuthentication? {
                if (socksUser.isEmpty() || requestorType != java.net.Authenticator.RequestorType.PROXY) return null
                return java.net.PasswordAuthentication(socksUser, socksPass.toCharArray())
            }
        })
        val attempt = probeAttempt.incrementAndGet()
        _state.value = ProbeState(running = true)
        Thread({
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort)))
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
            val deadline = System.currentTimeMillis() + 45_000L
            var error = ""
            try {
                val probe = Request.Builder().url("http://cp.cloudflare.com/generate_204").build()
                val start = System.currentTimeMillis()
                client.newCall(probe).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    resp.body?.bytes()
                }
                val ping = System.currentTimeMillis() - start

                val trace = httpGet(client, "https://www.cloudflare.com/cdn-cgi/trace")
                val f = fields(trace.replace('\n', '|'))
                if (attempt == probeAttempt.get()) {
                    CoreController.log("[probe] интернет OK · ping ${ping} мс")
                    _state.value = _state.value.copy(
                        running = true,
                        internet = true,
                        pingMs = ping,
                        exitIp = f["ip"].orEmpty(),
                        exitCountry = f["loc"].orEmpty().uppercase(),
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
                if (System.currentTimeMillis() < deadline) {
                    val speedStart = System.currentTimeMillis()
                    val bytes = download(client, "https://speed.cloudflare.com/__down?bytes=2000000", 4L shl 20, 12_000L)
                    val sec = (System.currentTimeMillis() - speedStart).coerceAtLeast(1) / 1000.0
                    if (attempt == probeAttempt.get()) {
                        _state.value = _state.value.copy(
                            downMbps = if (bytes > 0) bytes * 8 / sec / 1e6 else null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
                CoreController.log("[probe] ошибка: $error")
            } finally {
                runCatching { client.dispatcher.executorService.shutdown() }
                runCatching { client.connectionPool.evictAll() }
                if (attempt == probeAttempt.get()) {
                    _state.value = _state.value.copy(
                        running = false,
                        error = if (error.isNotBlank()) error else _state.value.error,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
            }
        }, "framecraft-probe-tor").apply { isDaemon = true }.start()
    }

    private fun httpGet(client: OkHttpClient, url: String): String {
        val req = Request.Builder().url(url).build()
        return client.newCall(req).execute().use { it.body?.string().orEmpty() }
    }

    private fun download(client: OkHttpClient, url: String, limit: Long, maxMs: Long): Long {
        val req = Request.Builder().url(url).build()
        var total = 0L
        val started = System.currentTimeMillis()
        val call = client.newCall(req)
        val watchdog = java.util.Timer(true).apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    if (System.currentTimeMillis() - started > maxMs) runCatching { call.cancel() }
                }
            }, maxMs + 200)
        }
        try {
            call.execute().use { resp ->
                val body = resp.body ?: return 0L
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    while (total < limit) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (System.currentTimeMillis() - started > maxMs) break
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            watchdog.cancel()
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
