package dev.framecraft.app.dns

import android.content.Context
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.SlipnetCrypto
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
        lastGoodId = ""
        _state.value = State()
    }

    internal fun order(candidates: List<Profile>, rotateFrom: String, lastGood: String): List<Profile> {
        if (candidates.isEmpty()) return emptyList()
        if (rotateFrom.isNotBlank()) {
            val index = candidates.indexOfFirst { it.id == rotateFrom }
            if (index < 0) return candidates
            return candidates.drop(index + 1) + candidates.take(index)
        }
        if (lastGood.isBlank()) return candidates
        val index = candidates.indexOfFirst { it.id == lastGood }
        if (index <= 0) return candidates
        return listOf(candidates[index]) + candidates.filterIndexed { i, _ -> i != index }
    }

    private fun buildCandidates(cfg: AppConfig, manual: Profile?): List<Profile> {
        val out = mutableListOf<Profile>()
        if (cfg.settings.dnsAuto) out += DnsAutoKeys.profiles(cfg.autoDns.keys)
        if (manual != null) out += manual
        return out.distinctBy { it.id }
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
            val message = "DNS: нет других ключей для переключения"
            _state.value = State(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        if (rotateFrom.isNotBlank()) lastGoodId = ""

        CoreController.log("[dns] роутер: кандидатов ${candidates.size}")
        _state.value = State(
            phase = Phase.STARTING,
            attempts = candidates.size,
            message = "Попытка 1/${candidates.size}",
        )
        var lastError = ""
        candidates.forEachIndexed { index, profile ->
            checkCancelled(run)
            val display = profile.name.ifBlank { profile.protocol }
            _state.value = State(
                phase = Phase.STARTING,
                attempt = index + 1,
                attempts = candidates.size,
                profileId = profile.id,
                profileName = display,
                protocol = profile.protocol,
                message = "Попытка ${index + 1}/${candidates.size} · $display",
                lastError = lastError,
            )
            CoreController.log("[dns] роутер: ${index + 1}/${candidates.size} · $display (${profile.protocol})")
            val res: Result<Unit> = try {
                start(profile)
            } catch (t: Throwable) {
                if (t is Cancelled) throw t
                Result.failure(t)
            }
            checkCancelled(run)
            if (res.isSuccess) {
                lastGoodId = profile.id
                connectedAt = System.currentTimeMillis()
                _state.value = _state.value.copy(
                    phase = Phase.CONNECTED,
                    profileId = profile.id,
                    profileName = display,
                    protocol = profile.protocol,
                    connectedSinceMs = connectedAt,
                    lastError = "",
                    message = "Подключено · $display",
                )
                CoreController.log("[dns] роутер: подключено · $display")
                return@runCatching profile
            }
            val err = res.exceptionOrNull()
            if (err is Cancelled || cancelled || runId != run) throw Cancelled()
            lastError = err?.message?.takeIf { it.isNotBlank() } ?: "ошибка подключения"
            CoreController.log("[dns] роутер: $display — $lastError")
            _state.value = _state.value.copy(lastError = lastError, message = "Сбой ключа · $display")
        }
        lastGoodId = ""
        val message = lastError.ifBlank { "DNS-ключи недоступны" }
        _state.value = _state.value.copy(phase = Phase.FAILED, message = message, lastError = lastError)
        throw IllegalStateException(message)
    }

    private fun checkCancelled(run: Long) {
        if (cancelled || runId != run || Thread.currentThread().isInterrupted) throw Cancelled()
    }

    fun isConnected(): Boolean = _state.value.phase == Phase.CONNECTED
}
