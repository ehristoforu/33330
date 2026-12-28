package dev.framecraft.app.tunnel

import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicInteger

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
    val ipUpdatedAtMs: Long = 0L,
) {
    val hasResult: Boolean get() = internet != null || exitIp.isNotBlank() || pingMs != null
}

internal sealed class ProbeRoute {
    abstract val label: String

    object Direct : ProbeRoute() {
        override val label: String = "direct"
    }

    data class Socks(
        val port: Int,
        val user: String = "",
        val pass: String = "",
    ) : ProbeRoute() {
        override val label: String get() = "socks:$port"
    }
}

object AutoProbe {
    fun run(settings: AppSettings, socksPort: Int = 0, user: String = "", pass: String = "") {
        if (!settings.probeEnabled || !settings.autoProbeAfterConnect) return
        val route = if (socksPort > 0) ProbeRoute.Socks(socksPort, user, pass) else ProbeRoute.Direct
        ProbeRunner.attach(route)
    }

    fun runDirectDelayed(settings: AppSettings, delayMs: Long = 1800L) {
        if (!settings.probeEnabled || !settings.autoProbeAfterConnect) return
        ProbeRunner.attach(ProbeRoute.Direct, delayMs)
    }
}

object ProbeRunner {
    private const val IP_REFRESH_INTERVAL_MS = 15_000L
    private const val MONITOR_TICK_MS = 4_000L

    private val _state = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = _state

    private val lock = Any()
    private val attempt = AtomicInteger(0)
    private val monitorGen = AtomicInteger(0)
    @Volatile private var activeProbe = 0
    @Volatile private var route: ProbeRoute? = null
    @Volatile private var monitorEnabled = false
    @Volatile private var lastExitCheckAt = 0L
    private var monitor: Thread? = null

    fun onCoreLine(line: String): Boolean = ProbeStateUpdates.onCoreLine(line, _state)

    fun onEngineStats(
        healthy: Boolean,
        pingMs: Long? = null,
        downMbps: Double? = null,
        upMbps: Double? = null,
        detail: String = "",
    ) = ProbeStateUpdates.onEngineStats(_state, healthy, pingMs, downMbps, upMbps, detail)

    fun onEngineOffline(detail: String = "") = ProbeStateUpdates.onEngineOffline(_state, detail)

    fun markRunning() = ProbeStateUpdates.markRunning(_state)

    fun reset() {
        attempt.incrementAndGet()
        monitorGen.incrementAndGet()
        synchronized(lock) {
            monitorEnabled = false
            route = null
            monitor?.interrupt()
            monitor = null
        }
        activeProbe = 0
        lastExitCheckAt = 0L
        _state.value = ProbeState()
    }

    fun runTor(socksPort: Int, socksUser: String = "", socksPass: String = "") {
        if (socksPort <= 0) {
            reset()
            _state.value = ProbeState(
                running = false,
                error = "Туннель ещё не подключён",
                updatedAtMs = System.currentTimeMillis(),
            )
            return
        }
        attach(ProbeRoute.Socks(socksPort, socksUser, socksPass))
    }

    fun runDirect() {
        attach(ProbeRoute.Direct)
    }

    internal fun attach(newRoute: ProbeRoute, delayMs: Long = 0L) {
        synchronized(lock) {
            route = newRoute
            monitorEnabled = true
            lastExitCheckAt = System.currentTimeMillis()
        }
        _state.value = ProbeState(
            running = true,
            updatedAtMs = System.currentTimeMillis(),
        )
        ensureMonitor()
        startFullProbe(newRoute, delayMs, keepResult = false)
    }

    fun rerun(): Boolean {
        val current = route ?: return false
        startFullProbe(current, 0L, keepResult = true)
        return true
    }

    fun requestExitRefresh(force: Boolean = false) {
        val current = route ?: return
        if (activeProbe != 0) return
        if (!force && System.currentTimeMillis() - lastExitCheckAt < 5_000L) return
        refreshIp(current)
    }

    fun onNetworkChanged() {
        if (route == null) return
        lastExitCheckAt = 0L
    }

    private fun isCurrent(myAttempt: Int, currentRoute: ProbeRoute): Boolean =
        myAttempt == attempt.get() && route == currentRoute

    private fun startFullProbe(currentRoute: ProbeRoute, delayMs: Long, keepResult: Boolean) {
        val myAttempt: Int
        synchronized(lock) {
            myAttempt = attempt.incrementAndGet()
            activeProbe = myAttempt
        }
        val now = System.currentTimeMillis()
        _state.value = if (keepResult) {
            _state.value.copy(running = true, error = "", updatedAtMs = now)
        } else {
            ProbeState(running = true, updatedAtMs = now)
        }
        Thread({
            try {
                if (delayMs > 0L) Thread.sleep(delayMs)
                if (!isCurrent(myAttempt, currentRoute)) return@Thread
                ProbeFullCheck.run(currentRoute) { isCurrent(myAttempt, currentRoute) }
            } catch (t: Throwable) {
                if (t is InterruptedException) return@Thread
                if (!isCurrent(myAttempt, currentRoute)) return@Thread
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log("[probe] ошибка: $message")
                Telemetry.onProbeResult(null, false)
                _state.value = _state.value.copy(
                    running = false,
                    internet = false,
                    error = message,
                    updatedAtMs = System.currentTimeMillis(),
                )
            } finally {
                if (activeProbe == myAttempt) {
                    activeProbe = 0
                    if (myAttempt == attempt.get()) {
                        _state.value = _state.value.copy(
                            running = false,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }, "framecraft-probe-$myAttempt").apply {
            isDaemon = true
            start()
        }
    }

    internal fun currentState(): ProbeState = _state.value

    internal fun updateState(next: ProbeState) {
        _state.value = next
    }

    internal fun markExitChecked(at: Long) {
        lastExitCheckAt = at
    }

    private fun ensureMonitor() {
        synchronized(lock) {
            if (monitor?.isAlive == true) return
            val gen = monitorGen.incrementAndGet()
            monitor = Thread({
                try {
                    while (monitorEnabled && gen == monitorGen.get()) {
                        Thread.sleep(MONITOR_TICK_MS)
                        if (!monitorEnabled || gen != monitorGen.get()) break
                        val current = route ?: break
                        if (activeProbe != 0) continue
                        if (System.currentTimeMillis() - lastExitCheckAt < IP_REFRESH_INTERVAL_MS) continue
                        refreshIp(current)
                    }
                } catch (_: InterruptedException) {
                }
            }, "framecraft-probe-monitor").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun refreshIp(currentRoute: ProbeRoute) {
        val myAttempt: Int
        synchronized(lock) {
            if (activeProbe != 0 || route != currentRoute || !monitorEnabled) return
            myAttempt = attempt.incrementAndGet()
            activeProbe = myAttempt
            lastExitCheckAt = System.currentTimeMillis()
        }
        Thread({
            try {
                val exit = ProbeTransport.resolveExitInfo(currentRoute)
                if (!isCurrent(myAttempt, currentRoute)) return@Thread
                val ip = exit.first
                if (ip.isBlank()) return@Thread
                val cur = _state.value
                val changed = ip != cur.exitIp
                val country = when {
                    exit.second.isNotBlank() -> exit.second
                    changed -> ""
                    else -> cur.exitCountry
                }
                val now = System.currentTimeMillis()
                lastExitCheckAt = now
                _state.value = cur.copy(
                    exitIp = ip,
                    exitCountry = country,
                    ipUpdatedAtMs = now,
                    updatedAtMs = if (changed) now else cur.updatedAtMs,
                    internet = true,
                    error = if (changed || cur.exitIp.isBlank()) "" else cur.error,
                )
                if (changed && cur.exitIp.isNotBlank()) {
                    CoreController.log("[probe] IP изменился: ${cur.exitIp} → $ip · ${country.ifBlank { "-" }}")
                } else if (cur.exitIp.isBlank()) {
                    CoreController.log("[probe] IP $ip · ${country.ifBlank { "-" }}")
                }
            } catch (_: Throwable) {
            } finally {
                if (activeProbe == myAttempt) activeProbe = 0
            }
        }, "framecraft-probe-ip").apply {
            isDaemon = true
            start()
        }
    }
}
