package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.content.SharedPreferences
import ca.psiphon.PsiphonTunnel
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.Telemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object PsiphonService {
    private const val PREFS = "framecraft_psiphon"
    private const val KEY_SHAPE = "ladder_shape"
    private const val KEY_RUNG = "winning_rung"
    private const val ATTRIBUTION_DELAY_MS = 2_500L

    internal val lock = ReentrantLock()
    internal val signal = lock.newCondition()
    internal val tx = AtomicLong(0L)
    internal val rx = AtomicLong(0L)

    internal val _state = MutableStateFlow(PsiphonUiState())
    val state: StateFlow<PsiphonUiState> = _state

    @Volatile private var tunnel: PsiphonTunnel? = null
    @Volatile internal var generation = 0
    @Volatile private var configJson = ""
    @Volatile internal var socksPort = 0
    @Volatile internal var connected = false
    @Volatile internal var exited = false
    @Volatile internal var cancelled = false
    @Volatile internal var onLost: (() -> Unit)? = null
    @Volatile internal var serverEntriesCache: String? = null
    @Volatile internal var appContext: Context? = null
    @Volatile internal var activeProtocol = ""
    @Volatile internal var inproxyInUse = false
    @Volatile private var pendingAttribution: PsiphonRung? = null
    @Volatile private var activeLadder: List<PsiphonRung> = emptyList()
    internal var prefs: SharedPreferences? = null
    private var activeRung = ""

    fun isConnected(): Boolean = connected && tunnel != null

    fun socksPort(): Int = socksPort

    fun connect(
        context: Context,
        settings: AppSettings,
        onLost: () -> Unit,
    ): Result<Unit> {
        val app = context.applicationContext ?: context
        appContext = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        psiphonLogServerListState(app)
        val entries = psiphonServerEntries(app)
        val ladder = orderedLadder(app, PsiphonConfig.rungs(settings))
        activeLadder = ladder
        if (ladder.isEmpty()) {
            val message = UiText.get(R.string.ui_psiphon_rezhim_nedostupen_cherez_socks5_server_i)
            update { it.copy(starting = false, connected = false, error = message) }
            return Result.failure(IllegalStateException(message))
        }
        val region = PsiphonCatalog.normalizeRegion(settings.psiphonRegion)
        update { it.copy(starting = true, connected = false, error = "", protocol = "", exitRegion = "", rung = "") }
        tx.set(0L)
        rx.set(0L)
        this.onLost = onLost
        cancelled = false
        var lastError = UiText.get(R.string.ui_psiphon_ne_udalos_podklyuchitsya)
        try {
            if (region != PsiphonCatalog.REGION_AUTO) {
                val first = ladder.first()
                log(UiText.get(R.string.ui_region_popytka_s, region, PsiphonConfig.REGION_PHASE_TIMEOUT_SECONDS))
                val pinned = attempt(app, settings, first, region, PsiphonConfig.REGION_PHASE_TIMEOUT_SECONDS, entries)
                if (pinned.isSuccess) return Result.success(Unit)
                log(UiText.get(R.string.ui_region_ne_otvetil_polnaya_lestnitsa, region))
            }
            for (rung in ladder) {
                if (cancelled) return Result.failure(IllegalStateException(UiText.get(R.string.ui_psiphon_otmeneno)))
                log(UiText.get(R.string.ui_stupen_s, rung.name, rung.label, rung.timeoutSeconds))
                val result = attempt(app, settings, rung, null, rung.timeoutSeconds, entries)
                if (result.isSuccess) return Result.success(Unit)
                lastError = "Psiphon: ${result.exceptionOrNull()?.message ?: UiText.get(R.string.ui_stupen_ne_srabotala, rung.name)}"
            }
        } catch (t: Throwable) {
            lastError = "Psiphon: ${psiphonErrorDetail(t)}"
        }
        update { it.copy(starting = false, connected = false, error = lastError) }
        return Result.failure(IllegalStateException(lastError))
    }

    private fun attempt(
        app: Context,
        settings: AppSettings,
        rung: PsiphonRung,
        regionPin: String?,
        timeoutSeconds: Int,
        entries: String,
    ): Result<Unit> {
        val gen = stopTunnelOnly(app)
        val localPort = psiphonReservePort()
        if (localPort <= 0) return Result.failure(IllegalStateException(UiText.get(R.string.ui_net_svobodnogo_lokalnogo_porta)))
        lock.withLock {
            configJson = PsiphonConfig.build(settings, localPort, psiphonDir(app).absolutePath, rung, regionPin).toString()
            socksPort = localPort
            connected = false
            exited = false
            activeProtocol = ""
            inproxyInUse = false
            activeRung = if (regionPin == null) rung.name else "REGION"
        }
        update { it.copy(rung = activeRung, socksPort = localPort) }
        val host = PsiphonTunnelHost(app, gen, { configJson })
        val created = try {
            PsiphonTunnel.newPsiphonTunnel(host).also { it.setVpnMode(false) }
        } catch (t: Throwable) {
            CoreController.log(UiText.get(R.string.ui_psiphon_oshibka_sozdaniya, psiphonErrorDetail(t)))
            return Result.failure(IllegalStateException(psiphonErrorDetail(t)))
        }
        lock.withLock {
            if (gen != generation) return Result.failure(IllegalStateException(UiText.get(R.string.ui_otmeneno_1df830)))
            tunnel = created
        }
        return try {
            created.startTunneling(entries)
            val deadline = System.currentTimeMillis() + (timeoutSeconds + 8) * 1000L
            lock.withLock {
                while (gen == generation && !connected && !exited && !cancelled && System.currentTimeMillis() < deadline) {
                    signal.await(200L, TimeUnit.MILLISECONDS)
                }
            }
            if (gen == generation && connected && !exited) {
                pendingAttribution = rung
                scheduleAttribution()
                val port = socksPort
                if (port <= 0) {
                    stopTunnelOnly(app)
                    return Result.failure(IllegalStateException(UiText.get(R.string.ui_socks_port_ne_poluchen)))
                }
                update {
                    it.copy(starting = false, connected = true, socksPort = port, rung = activeRung, error = "")
                }
                CoreController.log(UiText.get(R.string.ui_psiphon_podklyuchen_stupen_socks_127_0_0_1, activeRung, port))
                Result.success(Unit)
            } else {
                stopTunnelOnly(app)
                if (cancelled) Result.failure(IllegalStateException(UiText.get(R.string.ui_otmeneno_1df830)))
                else Result.failure(IllegalStateException(UiText.get(R.string.ui_stupen_net_podklyucheniya, rung.name)))
            }
        } catch (t: Throwable) {
            stopTunnelOnly(app)
            Result.failure(IllegalStateException(psiphonErrorDetail(t)))
        }
    }

    private fun scheduleAttribution() {
        val worker = Thread {
            runCatching { Thread.sleep(ATTRIBUTION_DELAY_MS) }
            val rung = pendingAttribution
            if (rung != null) {
                pendingAttribution = null
                val app = appContext
                if (app != null) attributeRung(app, rung)
            }
        }
        worker.name = "psiphon-attribution"
        worker.isDaemon = true
        worker.start()
    }

    private fun attributeRung(app: Context, active: PsiphonRung) {
        val ladder = activeLadder
        val protocol = activeProtocol
        val chosen = when {
            protocol.startsWith("INPROXY") -> ladder.firstOrNull { it.name == "C" } ?: active
            protocol.isNotBlank() -> {
                val matches = ladder.filter { protocol in it.preferredProtocols }
                when {
                    matches.size == 1 -> matches[0]
                    matches.any { it.name == active.name } -> active
                    matches.isNotEmpty() -> matches[0]
                    else -> active
                }
            }
            inproxyInUse -> ladder.firstOrNull { it.name == "C" } ?: active
            else -> active
        }
        rememberRung(app, chosen)
        if (chosen.name != active.name) {
            log(UiText.get(R.string.ui_stupen_zaschitana, active.name, chosen.name, protocol))
        }
    }

    fun stop() {
        cancelled = true
        lock.withLock {
            generation += 1
            connected = false
            exited = true
            signal.signalAll()
        }
        val current = tunnel
        tunnel = null
        runCatching { current?.stop() }
        onLost = null
        update { PsiphonUiState(availableRegions = it.availableRegions, starting = false) }
    }

    private fun stopTunnelOnly(app: Context): Int {
        val current: PsiphonTunnel?
        val gen: Int
        lock.withLock {
            gen = ++generation
            connected = false
            exited = true
            signal.signalAll()
            current = tunnel
            tunnel = null
        }
        runCatching { current?.stop() }
        if (current != null) runCatching { Thread.sleep(150L) }
        return gen
    }

    private fun orderedLadder(app: Context, rungs: List<PsiphonRung>): List<PsiphonRung> {
        if (rungs.size <= 1) return rungs
        val p = prefs ?: app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val shape = rungs.joinToString(",") { "${it.name}:${it.timeoutSeconds}" }
        val storedShape = p.getString(KEY_SHAPE, null)
        val storedRung = p.getString(KEY_RUNG, null)
        if (storedShape != shape) {
            p.edit().putString(KEY_SHAPE, shape).remove(KEY_RUNG).apply()
            return rungs
        }
        val idx = rungs.indexOfFirst { it.name == storedRung }
        if (idx <= 0) return rungs
        return rungs.drop(idx) + rungs.take(idx)
    }

    private fun rememberRung(app: Context, rung: PsiphonRung) {
        prefs?.edit()?.putString(KEY_RUNG, rung.name)?.apply()
    }

    internal fun handleSocksPort(gen: Int, port: Int) = psiphonHandleSocksPort(gen, port)

    internal fun handleConnecting(gen: Int) = psiphonHandleConnecting(gen)

    internal fun handleConnected(gen: Int) = psiphonHandleConnected(gen)

    internal fun handleExiting(gen: Int) = psiphonHandleExiting(gen)

    internal fun handleRegion(gen: Int, region: String) = psiphonHandleRegion(gen, region)

    internal fun handleRegions(gen: Int, regions: List<String>) = psiphonHandleRegions(gen, regions)

    internal fun handleClientAddress(gen: Int, address: String) = psiphonHandleClientAddress(gen, address)

    internal fun handleHomepage(gen: Int, homepage: String) = psiphonHandleHomepage(gen, homepage)

    internal fun handleClientRegion(gen: Int, region: String) = psiphonHandleClientRegion(gen, region)

    internal fun handleBytes(gen: Int, sent: Long, received: Long) = psiphonHandleBytes(gen, sent, received)

    internal fun handleDiagnostic(gen: Int, message: String) = psiphonHandleDiagnostic(gen, message)

    private fun log(text: String) {
        CoreController.log("[psiphon] $text")
    }

    internal fun update(transform: (PsiphonUiState) -> PsiphonUiState) {
        lock.withLock {
            _state.value = transform(_state.value)
        }
    }
}
