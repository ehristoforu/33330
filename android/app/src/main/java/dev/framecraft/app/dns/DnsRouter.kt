package dev.framecraft.app.dns
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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

    class Cancelled : Exception(UiText.get(R.string.ui_otmeneno_1df830))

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
            _state.value = State(phase = Phase.FETCHING, message = UiText.get(R.string.ui_zagruzka_dns_klyuchey))
            CoreController.log(UiText.get(R.string.ui_dns_avto_zagruzka_klyuchey))
            DnsAutoKeys.fetchAuto(ctx).onSuccess { fetched ->
                val saved = DnsAutoKeys.cacheFrom(fetched)
                val listener = DnsAutoKeys.cacheListener
                if (listener != null) listener(saved) else FrameCraftStore(ctx).saveDnsAutoCache(saved)
                effective = cfg.copy(autoDns = saved)
                val keyReady = SlipnetCrypto.isConfigured()
                CoreController.log(
                    UiText.get(R.string.ui_dns_avto_naydeno_klyuchey, saved.keys.size) +
                        if (saved.skippedLocked > 0) {
                            if (keyReady) UiText.get(R.string.ui_slipnet_enc_ne_rasshifrovano, saved.skippedLocked)
                            else UiText.get(R.string.ui_slipnet_enc_propuscheno_net_klyucha, saved.skippedLocked)
                        } else "",
                )
            }.onFailure { e ->
                fetchError = e.message ?: UiText.get(R.string.ui_oshibka_zagruzki_e09a5d)
                CoreController.log(UiText.get(R.string.ui_dns_avto_zagruzka_ne_udalas, fetchError))
            }
        }
        if (effective.settings.dnsAuto && effective.autoDns.keys.isNotEmpty()) {
            DnsAutoKeys.refreshAutoAsync(ctx, effective)
        }
        checkCancelled(run)

        val base = buildCandidates(effective, manual)
        if (base.isEmpty()) {
            val message = when {
                fetchError.isNotBlank() -> UiText.get(R.string.ui_dns_avto, fetchError)
                effective.settings.dnsAuto && effective.autoDns.skippedLocked > 0 ->
                    if (SlipnetCrypto.isConfigured()) {
                        UiText.get(R.string.ui_dns_avto_slipnet_enc_ne_udalos_rasshifrovat_ili, effective.autoDns.skippedLocked)
                    } else {
                        UiText.get(R.string.ui_dns_avto_tolko_zashifrovannye_slipnet_enc_klyuch, effective.autoDns.skippedLocked)
                    }
                effective.settings.dnsAuto -> UiText.get(R.string.ui_dns_avto_klyuchi_ne_naydeny)
                else -> UiText.get(R.string.ui_dns_profil_ne_vybran)
            }
            _state.value = State(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        val candidates = order(base, rotateFrom, if (rotateFrom.isBlank()) lastGoodId else "")
        if (candidates.isEmpty()) {
            val message = UiText.get(R.string.ui_dns_net_klyuchey_dlya_pereklyucheniya)
            _state.value = State(phase = Phase.FAILED, message = message, lastError = message)
            throw IllegalStateException(message)
        }
        if (rotateFrom.isNotBlank()) lastGoodId = ""

        val auto = effective.settings.dnsAuto
        val concurrency = if (auto) AUTO_CONCURRENCY else 1
        val timeoutMs = if (auto) AUTO_READY_TIMEOUT_MS else MANUAL_READY_TIMEOUT_MS
        CoreController.log(UiText.get(R.string.ui_dns_router_kandidatov_parallelno_do, candidates.size, concurrency))
        _state.value = State(
            phase = Phase.STARTING,
            attempts = candidates.size,
            message = UiText.get(R.string.ui_zapusk_proverki_klyuchey),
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
            val message = e.message?.takeIf { it.isNotBlank() } ?: _state.value.lastError.ifBlank { UiText.get(R.string.ui_dns_klyuchi_ne_naydeny) }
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
            message = UiText.get(R.string.ui_podklyuchenie_411342, display),
            lastError = "",
        )
        CoreController.log(UiText.get(R.string.ui_dns_router_vybran_klyuch, display, winner.protocol))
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
                message = UiText.get(R.string.ui_podklyucheno_70db59, display),
            )
            CoreController.log(UiText.get(R.string.ui_dns_router_podklyucheno, display))
            return@runCatching winner
        }
        val err = res.exceptionOrNull()
        if (err is Cancelled || cancelled || runId != run) throw Cancelled()
        runCatching { CarrierManager.stop() }
        lastGoodId = ""
        val message = err?.message?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_oshibka_podklyucheniya)
        _state.value = _state.value.copy(phase = Phase.FAILED, message = message, lastError = message)
        CoreController.log(UiText.get(R.string.ui_dns_router, display, message))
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
                    message = UiText.get(R.string.ui_proverka_ab3035, event.attempt, event.attempts, display),
                )
                CoreController.log(UiText.get(R.string.ui_dns_router_06c26f, event.attempt, event.attempts, display, event.profile.protocol))
            }
            CarrierRacePhase.FAILED -> {
                val err = event.error.ifBlank { UiText.get(R.string.ui_oshibka_podklyucheniya) }
                _state.value = _state.value.copy(lastError = err, message = UiText.get(R.string.ui_sboy_klyucha, display))
                CoreController.log(UiText.get(R.string.ui_dns_router, display, err))
            }
            CarrierRacePhase.CONNECTED -> Unit
        }
    }

    fun isConnected(): Boolean = _state.value.phase == Phase.CONNECTED
}
