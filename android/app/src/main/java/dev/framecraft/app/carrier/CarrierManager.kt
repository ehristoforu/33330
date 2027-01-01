package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.PipelineStepState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class CarrierState(
    val running: Boolean = false,
    val protocol: String = "",
    val socksPort: Int = 0,
    val message: String = "",
    val error: String = "",
    val logs: List<String> = emptyList(),
)

internal enum class CarrierRacePhase { STARTING, FAILED, CONNECTED }

internal data class CarrierRaceEvent(
    val phase: CarrierRacePhase,
    val profile: Profile,
    val attempt: Int,
    val attempts: Int,
    val error: String = "",
)

internal class CarrierCancelled : Exception(UiText.get(R.string.ui_ostanovleno_907d78))

object CarrierManager {
    private val _state = MutableStateFlow(CarrierState())
    val state: StateFlow<CarrierState> = _state

    private val lock = Any()
    private var active: CarrierLaunch? = null

    private data class ProbeResult(
        val launch: CarrierLaunch?,
        val profile: Profile,
        val cancelled: Boolean,
        val error: String,
    )

    fun isRunning(): Boolean {
        val current = synchronized(lock) { active } ?: return false
        if (!current.process.isAlive()) return false
        val lost = current.process.turnAccountLostReason()
        if (lost != null) {
            markDead(lost)
            return false
        }
        return true
    }

    fun currentSocksPort(): Int = synchronized(lock) { active?.tcpPort ?: 0 }

    fun currentKind(): CarrierKind? = synchronized(lock) { active?.kind }

    fun currentCredentials(): CarrierBridgeCredentials? = synchronized(lock) { active?.creds }

    private fun activate(launch: CarrierLaunch, isCancelled: () -> Boolean): Boolean {
        val old: CarrierLaunch?
        synchronized(lock) {
            if (isCancelled()) return false
            old = active
            active = launch
        }
        runCatching { old?.close() }
        _state.value = CarrierState(
            running = true,
            protocol = launch.kind.protocol,
            socksPort = launch.tcpPort,
            message = UiText.get(R.string.ui_gotov_e460d2, launch.kind.protocol),
        )
        CoreController.updatePipeline(
            provider = PipelineStepState.OK,
            carrier = PipelineStepState.OK,
            auth = PipelineStepState.OK,
        )
        return true
    }

    fun start(
        context: Context,
        profile: Profile,
        dns: List<String> = listOf("1.1.1.1", "8.8.8.8"),
        readyTimeoutMs: Long = 90_000L,
    ): Result<Int> = runCatching {
        stop()
        val kind = NativeCarrierRegistry.kindForProfile(profile)
            ?: error(UiText.get(R.string.ui_native_carrier_dlya_protokola_ne_podderzhivaetsy, profile.protocol))
        val isDns = NativeCarrierRegistry.isDnsProtocol(profile.protocol)
        val label = if (isDns) "dns" else "carrier"
        _state.value = CarrierState(protocol = kind.protocol, message = UiText.get(R.string.ui_zapusk_3a0006, kind.protocol))
        CoreController.log(UiText.get(R.string.ui_zapusk_d23c79, label, kind.protocol, kind.executable))
        CoreController.updatePipeline(provider = PipelineStepState.RUNNING)
        val launch = try {
            CarrierLauncher.createLaunch(context, profile, dns)
        } catch (e: Throwable) {
            _state.value = CarrierState(protocol = kind.protocol, error = e.message ?: UiText.get(R.string.ui_oshibka_zapuska_82c67c))
            CoreController.failPipeline()
            throw e
        }
        CoreController.log(UiText.get(R.string.ui_ozhidanie_socks5, label, kind.protocol))
        val ready = CarrierLauncher.awaitReady(launch, readyTimeoutMs) { false }
        if (!ready) {
            val reason = CarrierLauncher.failureReason(launch, readyTimeoutMs)
            launch.close()
            _state.value = CarrierState(protocol = kind.protocol, error = reason, message = UiText.get(R.string.ui_oshibka_15e588, kind.protocol))
            CoreController.failPipeline()
            CoreController.log(UiText.get(R.string.ui_oshibka_4b147d, label, kind.protocol, reason))
            error(reason)
        }
        if (!activate(launch) { false }) {
            launch.close()
            throw CarrierCancelled()
        }
        CoreController.log(UiText.get(R.string.ui_socks5_gotov_na_127_0_0_1, label, kind.protocol, launch.tcpPort))
        launch.tcpPort
    }.onFailure { e ->
        _state.value = _state.value.copy(running = false, error = e.message ?: UiText.get(R.string.ui_oshibka), message = "")
    }

    private fun probeTimeout(profile: Profile, defaultMs: Long): Long {
        val kind = NativeCarrierRegistry.kindForProfile(profile) ?: return defaultMs
        if (kind == CarrierKind.SOAR) {
            val root = runCatching { org.json.JSONObject(profile.carrierConfig) }.getOrNull()
            val soar = root?.optJSONObject("soar")
            val dial = soar?.optInt("dialTimeoutSeconds", 90)?.takeIf { it in 5..120 } ?: 90
            return maxOf(defaultMs, (dial + 5) * 1000L)
        }
        if (defaultMs > 60_000L) return defaultMs
        return when (kind) {
            CarrierKind.MASTERDNS, CarrierKind.COTTENDNS, CarrierKind.STORMNDS -> minOf(defaultMs, 45_000L)
            CarrierKind.DNSTT, CarrierKind.VAYDNS, CarrierKind.SLIPSTREAM -> minOf(defaultMs, 30_000L)
            else -> defaultMs
        }
    }

    internal fun race(
        context: Context,
        profiles: List<Profile>,
        dns: List<String>,
        timeoutMs: Long,
        concurrency: Int,
        isCancelled: () -> Boolean,
        onEvent: (CarrierRaceEvent) -> Unit,
    ): Result<Profile> = runCatching {
        if (profiles.isEmpty()) error(UiText.get(R.string.ui_dns_klyuchi_ne_naydeny))
        stop()
        val total = profiles.size
        val workers = concurrency.coerceIn(1, 4)
        val cancelFlag = AtomicBoolean(false)
        val next = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(workers) { r ->
            Thread(r, "framecraft-carrier-probe").apply { isDaemon = true }
        }
        val completion = ExecutorCompletionService<ProbeResult>(pool)
        fun cancelled() = cancelFlag.get() || isCancelled()
        fun submitOne(): Boolean {
            val idx = next.getAndIncrement()
            if (idx >= total || cancelled()) return false
            val candidate = profiles[idx]
            onEvent(CarrierRaceEvent(CarrierRacePhase.STARTING, candidate, idx + 1, total))
            completion.submit {
                if (cancelled()) return@submit ProbeResult(null, candidate, true, "")
                val launch = try {
                    CarrierLauncher.createLaunch(context, candidate, dns)
                } catch (t: Throwable) {
                    return@submit ProbeResult(null, candidate, false, t.message?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_oshibka_zapuska_44a389))
                }
                if (cancelled()) {
                    runCatching { launch.close() }
                    return@submit ProbeResult(null, candidate, true, "")
                }
                val ready = CarrierLauncher.awaitReady(launch, probeTimeout(candidate, timeoutMs)) { cancelled() }
                if (cancelled()) {
                    runCatching { launch.close() }
                    return@submit ProbeResult(null, candidate, true, "")
                }
                if (ready) return@submit ProbeResult(launch, candidate, false, "")
                val reason = CarrierLauncher.failureReason(launch, probeTimeout(candidate, timeoutMs))
                runCatching { launch.close() }
                ProbeResult(null, candidate, false, reason)
            }
            return true
        }
        var inflight = 0
        var chosen: CarrierLaunch? = null
        var activated = false
        var lastError = ""
        try {
            while (inflight < workers && submitOne()) inflight++
            while (inflight > 0 && chosen == null) {
                if (isCancelled()) cancelFlag.set(true)
                val future = completion.poll(100, TimeUnit.MILLISECONDS) ?: continue
                inflight--
                val res = runCatching { future.get() }.getOrElse { e ->
                    ProbeResult(null, profiles.first(), false, e.message?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_oshibka_proverki_00d53b))
                }
                if (res.launch != null && !cancelFlag.get() && !isCancelled()) {
                    chosen = res.launch
                    cancelFlag.set(true)
                } else {
                    res.launch?.let { runCatching { it.close() } }
                    if (!res.cancelled) {
                        val err = res.error.ifBlank { UiText.get(R.string.ui_ne_udalos_podklyuchitsya) }
                        lastError = err
                        onEvent(CarrierRaceEvent(CarrierRacePhase.FAILED, res.profile, 0, total, err))
                    }
                    if (chosen == null && !cancelled()) {
                        if (submitOne()) inflight++
                    }
                }
            }
            if (chosen == null) {
                cancelFlag.set(true)
                while (inflight > 0) {
                    val future = completion.poll(2, TimeUnit.SECONDS) ?: continue
                    inflight--
                    runCatching { future.get() }.getOrNull()?.launch?.let { runCatching { it.close() } }
                }
                if (isCancelled()) throw CarrierCancelled()
                error(lastError.ifBlank { UiText.get(R.string.ui_ne_udalos_podklyuchitsya_ni_po_odnomu_klyuchu) })
            }
            val winner = chosen
            cancelFlag.set(true)
            while (inflight > 0) {
                val future = completion.poll(2, TimeUnit.SECONDS) ?: continue
                inflight--
                runCatching { future.get() }.getOrNull()?.launch?.let { runCatching { it.close() } }
            }
            if (isCancelled()) {
                runCatching { winner.close() }
                chosen = null
                throw CarrierCancelled()
            }
            if (!activate(winner) { isCancelled() }) {
                runCatching { winner.close() }
                chosen = null
                throw CarrierCancelled()
            }
            activated = true
            onEvent(CarrierRaceEvent(CarrierRacePhase.CONNECTED, winner.profile, 0, total))
            winner.profile
        } finally {
            cancelFlag.set(true)
            pool.shutdownNow()
            if (chosen != null && !activated) runCatching { chosen?.close() }
        }
    }

    fun stop() {
        val old: CarrierLaunch?
        synchronized(lock) {
            old = active
            active = null
        }
        runCatching { old?.close() }
        if (_state.value.running || _state.value.socksPort != 0 || _state.value.message.isNotBlank()) {
            _state.value = CarrierState()
        }
    }

    fun markDead(reason: String) {
        if (_state.value.running) {
            _state.value = _state.value.copy(running = false, error = reason, message = "")
        }
    }
}
