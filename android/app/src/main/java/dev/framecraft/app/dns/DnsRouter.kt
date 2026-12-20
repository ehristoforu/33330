package dev.framecraft.app.dns

import android.content.Context
import dev.framecraft.app.carrier.CarrierCancelled
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.carrier.CarrierRaceEvent
import dev.framecraft.app.carrier.CarrierRacePhase
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.network.FrameCraftNetworkHelper
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

object DnsRouter {
    enum class Phase { IDLE, FETCHING, STARTING, CONNECTED, FAILED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val attempt: Int = 0,
        val attempts: Int = 0,
        val profileId: String = "",
        val profileName: String = "",
        val protocol: String = "",
        val message: String = "",
        val lastError: String = "",
        val connectedSinceMs: Long = 0L,
    )

    class Cancelled : Exception("отменено")

    private const val AUTO_CONCURRENCY = 4
    private const val AUTO_READY_TIMEOUT_MS = 60_000L
    private const val MANUAL_READY_TIMEOUT_MS = 90_000L

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var cancelled = false
    @Volatile private var runId = 0L
    private val runSeq = AtomicLong(0)
    private var lastGoodId = ""
    private var connectedAt = 0L

    fun stop() {
        runId = runSeq.incrementAndGet()
        cancelled = true
        connectedAt = 0L
        DnsTelemetry.reset()
        _state.value = State()
    }

    internal fun order(candidates: List<Profile>, rotateFrom: String, lastGood: String): List<Profile> {
        if (candidates.isEmpty()) return emptyList()
        if (rotateFrom.isNotBlank()) {
            val index = candidates.indexOfFirst { it.id == rotateFrom }
            if (index < 0) return candidates
            return candidates.drop(index + 1) + candidates.take(index + 1)
        }
        if (lastGood.isBlank()) return candidates
        val index = candidates.indexOfFirst { it.id == lastGood }
        if (index <= 0) return candidates
        return listOf(candidates[index]) + candidates.filterIndexed { i, _ -> i != index }
    }

    private fun buildCandidates(cfg: AppConfig, manual: Profile?): List<Profile> {
        val out = mutableListOf<Profile>()
        if (cfg.settings.dnsAuto) out += DnsAutoKeys.profiles(cfg.autoDns.keys)
        if (manual != null && (!cfg.settings.dnsAuto || out.isEmpty())) out += withResolvers(manual)
        return out.distinctBy { it.id }
    }

    private fun withResolvers(profile: Profile): Profile {
        val resolvers = profile.dns.map { it.trim() }.filter { it.isNotEmpty() }
        if (resolvers.isEmpty()) return profile
        val obj = runCatching { org.json.JSONObject(profile.carrierConfig) }.getOrElse { org.json.JSONObject() }
        obj.put("resolvers", org.json.JSONArray(resolvers))
        return profile.copy(carrierConfig = obj.toString())
    }

    private fun checkCancelled(run: Long) {
        if (cancelled || runId != run || Thread.currentThread().isInterrupted) throw Cancelled()
    }

    fun connect(
        ctx: Context,
        cfg: AppConfig,
        manual: Profile?,
        rotateFrom: String = "",
        start: (Profile) -> Result<Unit>,
    ): Result<Profile> = runCatching {
        val run = runSeq.incrementAndGet()
        runId = run
        cancelled = false
        connectedAt = 0L
        DnsTelemetry.reset()

        var effective = cfg
        var fetchError = ""
        if (cfg.settings.dnsAuto && cfg.autoDns.keys.isEmpty()) {
            _state.value = State(phase = Phase.FETCHING, message = "Загрузка DNS-ключей…")
            CoreController.log("[dns] авто: загрузка ключей")
            DnsAutoKeys.fetchAuto(ctx).onSuccess { fetched ->
                val saved = DnsAutoKeys.cacheFrom(fetched)
                val listener = DnsAutoKeys.cacheListener
                if (listener != null) listener(saved) else FrameCraftStore(ctx).saveDnsAutoCache(saved)
                effective = cfg.copy(autoDns = saved)
                val keyReady = SlipnetCrypto.isConfigured()
                CoreController.log(
                    "[dns] авто: найдено ${saved.keys.size} ключей" +
                        if (saved.skippedLocked > 0) {
                            if (keyReady) " · slipnet-enc не расшифровано: ${saved.skippedLocked}"
                            else " · slipnet-enc пропущено (нет ключа): ${saved.skippedLocked}"
                        } else "",
                )
            }.onFailure { e ->
                fetchError = e.message ?: "ошибка загрузки"
                CoreController.log("[dns] авто: загрузка не удалась: $fetchError")
            }
        }
        if (effective.settings.dnsAuto && effective.autoDns.keys.isNotEmpty()) {
            DnsAutoKeys.refreshAutoAsync(ctx, effective)
        }
        checkCancelled(run)

        val base = buildCandidates(effective, manual)
        if (base.isEmpty()) {
            val message = when {
                fetchError.isNotBlank() -> "DNS-авто: $fetchError"
                effective.settings.dnsAuto && effective.autoDns.skippedLocked > 0 ->
                    if (SlipnetCrypto.isConfigured()) {
                        "DNS-авто: slipnet-enc не удалось расшифровать или разобрать (${effective.autoDns.skippedLocked})"
                    } else {
                        "DNS-авто: только зашифрованные slipnet-enc (${effective.autoDns.skippedLocked}), ключ сборки CONFIG_ENCRYPTION_KEY не задан"
                    }
                effective.settings.dnsAuto -> "DNS-авто: ключи не найдены"
                else -> "DNS-профиль не выбран"
            }
            _state.value = State(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        val candidates = order(base, rotateFrom, if (rotateFrom.isBlank()) lastGoodId else "")
        if (candidates.isEmpty()) {
            val message = "DNS: нет ключей для переключения"
            _state.value = State(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        if (rotateFrom.isNotBlank()) lastGoodId = ""

        val auto = effective.settings.dnsAuto
        val concurrency = if (auto) AUTO_CONCURRENCY else 1
        val timeoutMs = if (auto) AUTO_READY_TIMEOUT_MS else MANUAL_READY_TIMEOUT_MS
        CoreController.log("[dns] роутер: кандидатов ${candidates.size} · параллельно до $concurrency")
        _state.value = State(
            phase = Phase.STARTING,
            attempts = candidates.size,
            message = "Запуск проверки ключей…",
        )

        val dns = runCatching { FrameCraftNetworkHelper.dnsServers(ctx) }
            .getOrDefault(emptyList())
            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val race = CarrierManager.race(
            context = ctx,
            profiles = candidates,
            dns = dns,
            timeoutMs = timeoutMs,
            concurrency = concurrency,
            isCancelled = { cancelled || runId != run },
        ) { event -> handleRaceEvent(run, event) }
        checkCancelled(run)
        val winner = race.getOrElse { e ->
            if (e is CarrierCancelled) throw Cancelled()
            val message = e.message?.takeIf { it.isNotBlank() } ?: _state.value.lastError.ifBlank { "DNS-ключи недоступны" }
            lastGoodId = ""
            _state.value = _state.value.copy(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        checkCancelled(run)

        val display = winner.name.ifBlank { winner.protocol }
        _state.value = _state.value.copy(
            phase = Phase.STARTING,
            profileId = winner.id,
            profileName = display,
            protocol = winner.protocol,
            message = "Подключение · $display",
            lastError = "",
        )
        CoreController.log("[dns] роутер: выбран ключ · $display (${winner.protocol})")
        val res: Result<Unit> = try {
            start(winner)
        } catch (t: Throwable) {
            if (t is Cancelled) throw t
            Result.failure(t)
        }
        checkCancelled(run)
        if (res.isSuccess) {
            lastGoodId = winner.id
            connectedAt = System.currentTimeMillis()
            _state.value = _state.value.copy(
                phase = Phase.CONNECTED,
                profileId = winner.id,
                profileName = display,
                protocol = winner.protocol,
                connectedSinceMs = connectedAt,
                lastError = "",
                message = "Подключено · $display",
            )
            CoreController.log("[dns] роутер: подключено · $display")
            return@runCatching winner
        }
        val err = res.exceptionOrNull()
        if (err is Cancelled || cancelled || runId != run) throw Cancelled()
        runCatching { CarrierManager.stop() }
        lastGoodId = ""
        val message = err?.message?.takeIf { it.isNotBlank() } ?: "ошибка подключения"
        _state.value = _state.value.copy(phase = Phase.FAILED, message = message, lastError = message)
        CoreController.log("[dns] роутер: $display — $message")
        throw IllegalStateException(message)
    }

    private fun handleRaceEvent(run: Long, event: CarrierRaceEvent) {
        if (cancelled || runId != run) return
        val display = event.profile.name.ifBlank { event.profile.protocol }
        when (event.phase) {
            CarrierRacePhase.STARTING -> {
                _state.value = _state.value.copy(
                    phase = Phase.STARTING,
                    attempt = event.attempt,
                    attempts = event.attempts,
                    profileId = event.profile.id,
                    profileName = display,
                    protocol = event.profile.protocol,
                    message = "Проверка ${event.attempt}/${event.attempts} · $display",
                )
                CoreController.log("[dns] роутер: ${event.attempt}/${event.attempts} · $display (${event.profile.protocol})")
            }
            CarrierRacePhase.FAILED -> {
                val err = event.error.ifBlank { "ошибка подключения" }
                _state.value = _state.value.copy(lastError = err, message = "Сбой ключа · $display")
                CoreController.log("[dns] роутер: $display — $err")
            }
            CarrierRacePhase.CONNECTED -> Unit
        }
    }

    fun isConnected(): Boolean = _state.value.phase == Phase.CONNECTED
}
