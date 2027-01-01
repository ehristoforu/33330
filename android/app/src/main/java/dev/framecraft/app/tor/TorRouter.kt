package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

object TorRouter {
    const val STALL_TIMEOUT_SECONDS = 45

    private val AUTO_FALLBACK = listOf(
        TorTransport.SNOWFLAKE,
        TorTransport.OBFS4,
        TorTransport.MEEK,
        TorTransport.SNOWFLAKE_AMP,
        TorTransport.DIRECT,
    )

    enum class Phase { IDLE, FETCHING, STARTING, BOOTSTRAPPING, CONNECTED, RECONNECTING, FAILED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val attempt: Int = 0,
        val attempts: Int = 0,
        val transport: String = "",
        val bridgeCount: Int = 0,
        val progress: Int = -1,
        val message: String = "",
        val lastError: String = "",
        val connectedSinceMs: Long = 0L,
    )

    class Cancelled : Exception(UiText.get(R.string.ui_otmeneno_1df830))

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var cancelled = false
    @Volatile private var runId = 0L
    private val runSeq = AtomicLong(0)
    private var connectedAt = 0L
    private var lastGoodKey = ""

    fun onProgress(pct: Int) {
        _state.value = _state.value.copy(progress = pct, phase = Phase.BOOTSTRAPPING)
    }

    fun markConnected() {
        connectedAt = if (connectedAt > 0) connectedAt else System.currentTimeMillis()
        CoreController.setTorProgress(100)
        _state.value = _state.value.copy(
            phase = Phase.CONNECTED,
            progress = 100,
            connectedSinceMs = connectedAt,
            message = UiText.get(R.string.ui_podklyucheno),
        )
    }

    fun stop() {
        runId = runSeq.incrementAndGet()
        cancelled = true
        TorEngine.cancel()
        connectedAt = 0L
        lastGoodKey = ""
        _state.value = State()
    }

    fun connect(
        ctx: Context,
        cfg: AppConfig,
        profile: Profile,
        onReady: () -> Unit,
    ): Result<Unit> = runCatching {
        val run = runSeq.incrementAndGet()
        runId = run
        cancelled = false
        connectedAt = 0L
        val mode = TorPlanner.modeFor(cfg, profile)
        val label = TorTransport.label(mode)
        if (mode == TorTransport.AUTO) TorBridges.refreshAutoAsync(ctx, cfg)

        val baseSpecs = candidates(ctx, cfg, profile, mode)
        if (baseSpecs.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_net_podhodyaschih_transportov))
        val specs = orderSpecs(baseSpecs, mode)
        CoreController.setTorProgress(-1)
        _state.value = State(
            phase = Phase.STARTING,
            attempts = specs.size,
            transport = label,
            message = UiText.get(R.string.ui_podgotovka_044d61, label),
        )

        var lastError = ""
        specs.forEachIndexed { index, spec ->
            checkCancelled(run)
            val attempt = index + 1
            CoreController.setTorProgress(-1)
            _state.value = _state.value.copy(
                phase = Phase.STARTING,
                attempt = attempt,
                attempts = specs.size,
                transport = label,
                bridgeCount = spec.bridges.size,
                progress = -1,
                lastError = lastError,
                message = UiText.get(R.string.ui_popytka, attempt, specs.size, label),
            )
            val res = TorEngine.start(ctx, profile, cfg, STALL_TIMEOUT_SECONDS, spec)
            checkCancelled(run)
            if (res.isSuccess) {
                lastGoodKey = specKey(spec)
                onReady()
                markConnected()
                CoreController.log(UiText.get(R.string.ui_tor_podklyucheno_mostov, label, spec.bridges.size))
                return@runCatching
            }
            val err = res.exceptionOrNull()
            if (err is TorEngine.TorCancelled || cancelled || runId != run) throw Cancelled()
            lastError = err?.message ?: UiText.get(R.string.ui_neizvestnaya_oshibka)
            CoreController.log("[tor] $label: $lastError")
            _state.value = _state.value.copy(lastError = lastError, message = UiText.get(R.string.ui_perepodklyuchenie, label))
            if (cancelled || runId != run) throw Cancelled()
            TorEngine.hardStop(ctx)
        }
        lastGoodKey = ""
        _state.value = _state.value.copy(phase = Phase.FAILED, message = lastError)
        throw IllegalStateException(lastError)
    }

    private fun specKey(spec: TorSpec): String =
        "${spec.mode.id}:${spec.pluginKey}:${spec.bridges.firstOrNull().orEmpty()}"

    private fun orderSpecs(specs: List<TorSpec>, mode: TorTransport): List<TorSpec> {
        if (lastGoodKey.isBlank()) return specs
        if (mode != TorTransport.AUTO) {
            return specs.sortedBy { if (specKey(it) == lastGoodKey) 0 else 1 }
        }
        val index = specs.indexOfFirst { it.source == "auto" && specKey(it) == lastGoodKey }
        if (index <= 0) return specs
        val chosen = specs[index]
        return listOf(chosen) + specs.filterIndexed { i, _ -> i != index }
    }

    private fun candidates(
        ctx: Context,
        cfg: AppConfig,
        p: Profile,
        mode: TorTransport,
    ): List<TorSpec> = when (mode) {
        TorTransport.AUTO -> autoCandidates(ctx, cfg, p)
        TorTransport.CUSTOM -> runCatching { TorPlanner.customSpecs(cfg, p) }
            .getOrElse { listOf(TorPlanner.specFor(ctx, cfg, p, mode)) }
            .ifEmpty { listOf(TorPlanner.specFor(ctx, cfg, p, mode)) }
        else -> listOf(TorPlanner.specFor(ctx, cfg, p, mode))
    }

    private fun autoCandidates(ctx: Context, cfg: AppConfig, p: Profile): List<TorSpec> {
        val out = mutableListOf<TorSpec>()
        val fetched = TorPlanner.autoSpecs(ctx, cfg)
        out += fetched
        if (fetched.none { it.pluginKey == "webtunnel" }) {
            TorPlanner.builtinWebtunnelSpec(ctx)?.let { out += it }
        }
        runCatching { TorPlanner.customSpecs(cfg, p) }.getOrNull().orEmpty()
            .filter { it.bridges.isNotEmpty() }
            .forEach { out += it.copy(mode = TorTransport.AUTO) }
        for (target in AUTO_FALLBACK) {
            val spec = runCatching { TorPlanner.specFor(ctx, cfg, p, target) }.getOrNull() ?: continue
            if (target != TorTransport.DIRECT && spec.bridges.isEmpty()) continue
            out += spec.copy(mode = TorTransport.AUTO)
        }
        return out.distinctBy { "${it.pluginKey}|${it.amp}|${it.bridges.firstOrNull().orEmpty()}" }
    }

    private fun checkCancelled(run: Long) {
        if (cancelled || runId != run || Thread.currentThread().isInterrupted) throw Cancelled()
    }

    fun isConnected(): Boolean = _state.value.phase == Phase.CONNECTED
}
