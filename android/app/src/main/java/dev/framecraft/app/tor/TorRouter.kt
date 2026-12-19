package dev.framecraft.app.tor

import android.content.Context
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object TorRouter {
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

    class Cancelled : Exception("отменено")

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var cancelled = false
    private var connectedAt = 0L
    private var lastGoodKey = ""

    fun onProgress(pct: Int) {
        _state.value = _state.value.copy(progress = pct, phase = Phase.BOOTSTRAPPING)
    }

    fun markConnected() {
        connectedAt = if (connectedAt > 0) connectedAt else System.currentTimeMillis()
        _state.value = _state.value.copy(
            phase = Phase.CONNECTED,
            progress = 100,
            connectedSinceMs = connectedAt,
            message = "Подключено",
        )
    }

    fun stop() {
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
        cancelled = false
        connectedAt = 0L
        var active = cfg
        val mode = TorTransport.normalize(profile.torTransport.ifBlank { cfg.settings.torTransport }, false)

        if (mode != TorTransport.DIRECT && BuiltinBridges.isOutdated(ctx)) {
            _state.value = _state.value.copy(phase = Phase.FETCHING, message = "Обновляю мосты")
            val refreshed = BuiltinBridges.refreshFromMoat(ctx)
            if (refreshed.isSuccess) {
                CoreController.log("[tor] встроенные мосты обновлены")
            } else {
                BuiltinBridges.markChecked(ctx)
                CoreController.log("[tor] обновление мостов: ${refreshed.exceptionOrNull()?.message ?: "ошибка"}")
            }
        }

        if (mode == TorTransport.AUTO) {
            active = ensureAutoCache(ctx, cfg)
        }

        val baseSpecs = candidates(ctx, active, profile)
        if (baseSpecs.isEmpty()) throw IllegalStateException("нет доступных транспортов")
        val specs = if (lastGoodKey.isBlank()) baseSpecs else
            baseSpecs.sortedBy { if (specKey(it) == lastGoodKey) 0 else 1 }
        _state.value = State(
            phase = Phase.STARTING,
            attempts = specs.size,
            message = "Подготовка",
        )

        var lastError = ""
        specs.forEachIndexed { index, spec ->
            checkCancelled()
            val attempt = index + 1
            _state.value = _state.value.copy(
                phase = Phase.STARTING,
                attempt = attempt,
                attempts = specs.size,
                transport = spec.label,
                bridgeCount = spec.bridges.size,
                progress = -1,
                lastError = lastError,
                message = "Попытка $attempt/${specs.size} · ${spec.label}",
            )
            val stall = active.settings.torAutoStallSeconds
            val res = TorEngine.start(ctx, profile, active, stall, spec)
            if (res.isSuccess) {
                lastGoodKey = specKey(spec)
                onReady()
                markConnected()
                CoreController.log("[tor] подключено · ${spec.label} · мостов ${spec.bridges.size}")
                return@runCatching
            }
            val err = res.exceptionOrNull()
            if (err is TorEngine.TorCancelled || cancelled) throw Cancelled()
            lastError = err?.message ?: "неизвестная ошибка"
            CoreController.log("[tor] ${spec.label}: $lastError")
            _state.value = _state.value.copy(lastError = lastError)
            TorEngine.hardStop(ctx)
        }
        lastGoodKey = ""
        _state.value = _state.value.copy(phase = Phase.FAILED, message = lastError)
        throw IllegalStateException(lastError)
    }

    private fun specKey(spec: TorSpec): String =
        "${spec.mode.id}:${spec.pluginKey}:${spec.bridges.firstOrNull().orEmpty()}"

    private fun ensureAutoCache(ctx: Context, cfg: AppConfig): AppConfig {
        val cache = cfg.autoBridges
        val fresh = cache.bridges.isNotEmpty() &&
            System.currentTimeMillis() - cache.fetchedAtMs < cfg.settings.torAutoTtlHours * 3_600_000L
        if (fresh) return cfg

        _state.value = _state.value.copy(phase = Phase.FETCHING, message = "Получаю мосты")
        val fetched = TorBridges.fetchAuto(
            ctx,
            cfg.settings.torAutoCount,
            cfg.settings.torAutoTestBeforeUse,
            cfg.settings.torAutoSource,
        ).getOrNull()

        if (fetched == null || fetched.bridges.isEmpty()) {
            CoreController.log("[tor] авто: не удалось обновить мосты, беру кэш")
            return cfg
        }
        val saved = FrameCraftStore(ctx).saveAutoCache(
            AutoBridgeCache(
                bridges = fetched.bridges,
                fetchedAtMs = System.currentTimeMillis(),
                source = fetched.source,
                lastTestedAtMs = System.currentTimeMillis(),
                lastAliveCount = fetched.bridges.size,
            ),
        )
        CoreController.log("[tor] авто: ${fetched.bridges.size} мостов (${fetched.source})")
        return saved
    }

    private fun candidates(ctx: Context, cfg: AppConfig, p: Profile): List<TorSpec> {
        val primary = TorPlanner.build(ctx, cfg, p)
        val out = if (primary.mode == TorTransport.CUSTOM) {
            runCatching { TorPlanner.customSpecs(cfg, p) }.getOrElse { listOf(primary) }.toMutableList()
        } else {
            mutableListOf(primary)
        }
        val mode = primary.mode
        val allowFallback = mode == TorTransport.AUTO ||
            (mode == TorTransport.CUSTOM && cfg.settings.torCustomFailoverSets) ||
            cfg.settings.torExplicitFailover
        if (!allowFallback) return out

        val order = cfg.settings.torAutoFailoverOrder.split(',').map { it.trim() }
        for (token in order) {
            val target = runCatching { TorTransport.valueOf(token.uppercase().replace('-', '_')) }
                .getOrNull() ?: continue
            if (target == mode || target == TorTransport.AUTO) continue
            if (out.any { it.mode == target }) continue
            runCatching { TorPlanner.specFor(ctx, cfg, p, target) }
                .onSuccess { if (it.bridges.isNotEmpty() || it.plugin == null) out += it }
        }

        if (mode == TorTransport.CUSTOM && cfg.settings.torCustomFailoverSets &&
            p.torBridgeGroup.isNotBlank()
        ) {
            val group = cfg.profiles
                .filter { it.torBridgeGroup == p.torBridgeGroup && it.torBridges.isNotBlank() }
                .sortedBy { if (it.id == p.id) 0 else 1 }
            for (bp in group) {
                if (out.any { it.bridges == listOf(bp.torBridges.trim()) }) continue
                runCatching { TorPlanner.specFor(ctx, cfg, bp, TorTransport.CUSTOM) }
                    .onSuccess { out += it }
            }
        }
        if (mode == TorTransport.CUSTOM && cfg.settings.torCustomFailoverSets) {
            for (set in cfg.bridgeSets) {
                if (set.id == cfg.settings.torCustomBridgeSetId || set.bridges.isEmpty()) continue
                val plugin = runCatching { TorPlanner.pluginFor(set.bridges) }.getOrNull()
                out += TorSpec(
                    TorTransport.CUSTOM,
                    plugin,
                    TorPlanner.pluginKeyFor(plugin),
                    set.bridges,
                    false,
                    set.name,
                )
            }
        }
        return out
    }

    private fun checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw Cancelled()
    }

    fun isConnected(): Boolean = _state.value.phase == Phase.CONNECTED
}
