package dev.framecraft.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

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
                error = "Туннель ещё не подключён",
                updatedAtMs = System.currentTimeMillis(),
            )
            return
        }
        val attempt = probeAttempt.incrementAndGet()
        _state.value = ProbeState(running = true)
        Thread({
            val deadline = System.currentTimeMillis() + 45_000L
            var error = ""
            try {
                val start = System.currentTimeMillis()
                val probe = Socks5Wire.request(
                    socksPort, socksUser, socksPass,
                    "https://cp.cloudflare.com/generate_204",
                    maxBody = 64,
                    connectTimeoutMs = 8_000,
                    readTimeoutMs = 12_000,
                    totalTimeoutMs = 15_000,
                )
                if (probe.code !in 200..399) throw IOException("HTTP ${probe.code}")
                val ping = System.currentTimeMillis() - start
                val trace = Socks5Wire.request(
                    socksPort, socksUser, socksPass,
                    "https://www.cloudflare.com/cdn-cgi/trace",
                    maxBody = 8192,
                    connectTimeoutMs = 8_000,
                    readTimeoutMs = 12_000,
                    totalTimeoutMs = 15_000,
                )
                if (trace.code !in 200..299) throw IOException("HTTP ${trace.code}")
                val f = fields(String(trace.body, Charsets.UTF_8).replace('\n', '|'))
                if (attempt == probeAttempt.get()) {
                    CoreController.log("[probe] интернет OK · ping $ping мс")
                    Telemetry.onProbeResult(ping, true)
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
                    val bytes = runCatching {
                        Socks5Wire.request(
                            socksPort, socksUser, socksPass,
                            "https://speed.cloudflare.com/__down?bytes=2000000",
                            maxBody = 4 shl 20,
                            connectTimeoutMs = 8_000,
                            readTimeoutMs = 12_000,
                            totalTimeoutMs = 12_000,
                        ).body.size.toLong()
                    }.getOrDefault(0L)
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
                Telemetry.onProbeResult(null, false)
            } finally {
                if (attempt == probeAttempt.get()) {
                    _state.value = _state.value.copy(
                        running = false,
                        error = if (error.isNotBlank()) error else _state.value.error,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
            }
        }, "framecraft-probe-socks").apply { isDaemon = true }.start()
    }

    private fun fields(s: String): Map<String, String> =
        s.split('|', '&')
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
            }
            .toMap()
}
