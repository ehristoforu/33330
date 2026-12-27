package dev.framecraft.app.tunnel

import dev.framecraft.app.data.AppSettings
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

object AutoProbe {
    fun run(settings: AppSettings, socksPort: Int = 0, user: String = "", pass: String = "") {
        if (!settings.probeEnabled || !settings.autoProbeAfterConnect) return
        if (socksPort > 0) ProbeRunner.runTor(socksPort, user, pass) else ProbeRunner.runDirect()
    }

    fun runDirectDelayed(settings: AppSettings, delayMs: Long = 1800L) {
        if (!settings.probeEnabled || !settings.autoProbeAfterConnect) return
        Thread({
            runCatching { Thread.sleep(delayMs) }
            ProbeRunner.runDirect()
        }, "framecraft-auto-probe").apply { isDaemon = true }.start()
    }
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

    fun onEngineStats(
        healthy: Boolean,
        pingMs: Long? = null,
        downMbps: Double? = null,
        upMbps: Double? = null,
        detail: String = "",
    ) {
        val cur = _state.value
        if (cur.running) return
        if (pingMs != null) Telemetry.onProbeResult(pingMs, healthy)
        _state.value = cur.copy(
            internet = healthy,
            pingMs = pingMs ?: cur.pingMs,
            downMbps = downMbps ?: cur.downMbps,
            upMbps = upMbps ?: cur.upMbps,
            error = if (healthy) "" else detail,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun onEngineOffline(detail: String = "") {
        val cur = _state.value
        if (cur.running) return
        _state.value = cur.copy(error = detail, updatedAtMs = System.currentTimeMillis())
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
                var ping: Long? = null
                var fallbackPing: Long? = null
                var lastError: Throwable? = null
                for (url in ProbePolicy.connectivityUrls) {
                    val result = runCatching {
                        Socks5Wire.request(
                            socksPort, socksUser, socksPass,
                            url,
                            maxBody = 64,
                            connectTimeoutMs = 8_000,
                            readTimeoutMs = 12_000,
                            totalTimeoutMs = 15_000,
                        )
                    }
                    val response = result.getOrNull()
                    if (response != null) {
                        val elapsed = System.currentTimeMillis() - start
                        if (ProbePolicy.isPreferred(response.code)) {
                            ping = elapsed
                            break
                        }
                        if (ProbePolicy.isReachableResponse(response.code) && fallbackPing == null) {
                            fallbackPing = elapsed
                        }
                    } else {
                        lastError = result.exceptionOrNull()
                    }
                }
                val pingMs = ping ?: fallbackPing
                    ?: throw (lastError ?: IOException("HTTP недоступен"))
                val trace = runCatching {
                    Socks5Wire.request(
                        socksPort, socksUser, socksPass,
                        ProbePolicy.traceUrl,
                        maxBody = 8192,
                        connectTimeoutMs = 8_000,
                        readTimeoutMs = 12_000,
                        totalTimeoutMs = 15_000,
                    )
                }.getOrNull()
                val traceInfo = if (trace != null && trace.code in 200..299) {
                    ProbePolicy.parseTrace(String(trace.body, Charsets.UTF_8))
                } else {
                    "" to ""
                }
                if (attempt == probeAttempt.get()) {
                    CoreController.log("[probe] интернет OK · ping $pingMs мс")
                    Telemetry.onProbeResult(pingMs, true)
                    _state.value = _state.value.copy(
                        running = true,
                        internet = true,
                        pingMs = pingMs,
                        exitIp = traceInfo.first,
                        exitCountry = traceInfo.second,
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

    fun runDirect() {
        val attempt = probeAttempt.incrementAndGet()
        _state.value = ProbeState(running = true)
        Thread({
            val deadline = System.currentTimeMillis() + 45_000L
            var error = ""
            try {
                val start = System.currentTimeMillis()
                var ping: Long? = null
                var fallbackPing: Long? = null
                var lastError: Throwable? = null
                for (url in ProbePolicy.connectivityUrls) {
                    val result = runCatching {
                        DirectWire.request(url, maxBody = 64, connectTimeoutMs = 8_000, readTimeoutMs = 12_000)
                    }
                    val response = result.getOrNull()
                    if (response != null) {
                        val elapsed = System.currentTimeMillis() - start
                        if (ProbePolicy.isPreferred(response.code)) {
                            ping = elapsed
                            break
                        }
                        if (ProbePolicy.isReachableResponse(response.code) && fallbackPing == null) {
                            fallbackPing = elapsed
                        }
                    } else {
                        lastError = result.exceptionOrNull()
                    }
                }
                val pingMs = ping ?: fallbackPing ?: throw (lastError ?: IOException("HTTP недоступен"))
                val trace = runCatching {
                    DirectWire.request(ProbePolicy.traceUrl, maxBody = 8192, connectTimeoutMs = 8_000, readTimeoutMs = 12_000)
                }.getOrNull()
                val traceInfo = if (trace != null && trace.code in 200..299) {
                    ProbePolicy.parseTrace(String(trace.body, Charsets.UTF_8))
                } else {
                    "" to ""
                }
                if (attempt == probeAttempt.get()) {
                    CoreController.log("[probe] интернет OK · ping $pingMs мс")
                    Telemetry.onProbeResult(pingMs, true)
                    val cur = _state.value
                    _state.value = cur.copy(
                        running = true,
                        internet = true,
                        pingMs = pingMs,
                        exitIp = traceInfo.first.ifBlank { cur.exitIp },
                        exitCountry = traceInfo.second.ifBlank { cur.exitCountry },
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
                if (System.currentTimeMillis() < deadline) {
                    val speedStart = System.currentTimeMillis()
                    val bytes = runCatching {
                        DirectWire.request(
                            "https://speed.cloudflare.com/__down?bytes=2000000",
                            maxBody = 4 shl 20,
                            connectTimeoutMs = 8_000,
                            readTimeoutMs = 12_000,
                        ).body.size.toLong()
                    }.getOrDefault(0L)
                    val sec = (System.currentTimeMillis() - speedStart).coerceAtLeast(1) / 1000.0
                    if (attempt == probeAttempt.get() && bytes > 0) {
                        _state.value = _state.value.copy(
                            downMbps = bytes * 8 / sec / 1e6,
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
        }, "framecraft-probe-direct").apply { isDaemon = true }.start()
    }

    private fun fields(s: String): Map<String, String> =
        s.split('|', '&')
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
            }
            .toMap()
}
