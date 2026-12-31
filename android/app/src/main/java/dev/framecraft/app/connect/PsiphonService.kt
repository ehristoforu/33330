package dev.framecraft.app.connect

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
    private const val KEY_EXIT_REGION = "last_exit_region"
    private const val KEY_EXIT_IP = "last_ip"
    private const val ATTRIBUTION_DELAY_MS = 2_500L

    private val lock = ReentrantLock()
    private val signal = lock.newCondition()
    private val tx = AtomicLong(0L)
    private val rx = AtomicLong(0L)

    private val _state = MutableStateFlow(PsiphonUiState())
    val state: StateFlow<PsiphonUiState> = _state

    @Volatile private var tunnel: PsiphonTunnel? = null
    @Volatile private var generation = 0
    @Volatile private var configJson = ""
    @Volatile private var socksPort = 0
    @Volatile private var connected = false
    @Volatile private var exited = false
    @Volatile private var cancelled = false
    @Volatile private var onLost: (() -> Unit)? = null
    @Volatile private var serverEntriesCache: String? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var activeProtocol = ""
    @Volatile private var inproxyInUse = false
    @Volatile private var pendingAttribution: PsiphonRung? = null
    @Volatile private var activeLadder: List<PsiphonRung> = emptyList()
    private var prefs: SharedPreferences? = null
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
        logServerListState(app)
        val entries = serverEntries(app)
        val ladder = orderedLadder(app, PsiphonConfig.rungs(settings))
        activeLadder = ladder
        if (ladder.isEmpty()) {
            val message = "Psiphon: выбранный режим недоступен через SOCKS5-прокси или WARP"
            update { it.copy(starting = false, connected = false, error = message) }
            return Result.failure(IllegalStateException(message))
        }
        val region = PsiphonCatalog.normalizeRegion(settings.psiphonRegion)
        update { it.copy(starting = true, connected = false, error = "", protocol = "", exitRegion = "", rung = "") }
        tx.set(0L)
        rx.set(0L)
        this.onLost = onLost
        cancelled = false
        var lastError = "Psiphon: не удалось подключиться"
        try {
            if (region != PsiphonCatalog.REGION_AUTO) {
                val first = ladder.first()
                log("регион $region · попытка ${PsiphonConfig.REGION_PHASE_TIMEOUT_SECONDS} с")
                val pinned = attempt(app, settings, first, region, PsiphonConfig.REGION_PHASE_TIMEOUT_SECONDS, entries)
                if (pinned.isSuccess) return Result.success(Unit)
                log("регион $region не ответил · полная лестница")
            }
            for (rung in ladder) {
                if (cancelled) return Result.failure(IllegalStateException("Psiphon: отменено"))
                log("ступень ${rung.name} (${rung.label}) · ${rung.timeoutSeconds} с")
                val result = attempt(app, settings, rung, null, rung.timeoutSeconds, entries)
                if (result.isSuccess) return Result.success(Unit)
                lastError = "Psiphon: ${result.exceptionOrNull()?.message ?: "ступень ${rung.name} не сработала"}"
            }
        } catch (t: Throwable) {
            lastError = "Psiphon: ${errorDetail(t)}"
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
        val localPort = reservePort()
        if (localPort <= 0) return Result.failure(IllegalStateException("нет свободного локального порта"))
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
            CoreController.log("[psiphon] ошибка создания: ${errorDetail(t)}")
            return Result.failure(IllegalStateException(errorDetail(t)))
        }
        lock.withLock {
            if (gen != generation) return Result.failure(IllegalStateException("отменено"))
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
                    return Result.failure(IllegalStateException("SOCKS-порт не получен"))
                }
                update {
                    it.copy(starting = false, connected = true, socksPort = port, rung = activeRung, error = "")
                }
                CoreController.log("[psiphon] подключён · ступень $activeRung · SOCKS 127.0.0.1:$port")
                Result.success(Unit)
            } else {
                stopTunnelOnly(app)
                if (cancelled) Result.failure(IllegalStateException("отменено"))
                else Result.failure(IllegalStateException("ступень ${rung.name}: нет подключения"))
            }
        } catch (t: Throwable) {
            stopTunnelOnly(app)
            Result.failure(IllegalStateException(errorDetail(t)))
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
            log("ступень ${active.name} → засчитана ${chosen.name} ($protocol)")
        }
    }

    private fun logServerListState(app: Context) {
        val file = File(psiphonDir(app), "psiphon_remote_server_list")
        if (file.isFile && file.length() > 0L) {
            log("список серверов: ${file.length()} байт")
        } else {
            log("список серверов: встроенный (внешний ещё не загружен)")
        }
    }

    private fun errorDetail(t: Throwable): String {
        val parts = ArrayList<String>()
        var current: Throwable? = t
        var depth = 0
        while (current != null && depth < 4) {
            val name = current.javaClass.simpleName.ifBlank { current.javaClass.name }
            val message = current.message?.trim().orEmpty()
            parts.add(if (message.isEmpty() || message == name) name else "$name: $message")
            current = current.cause
            depth++
        }
        return parts.joinToString(" | ").take(500)
    }

    private fun reservePort(): Int = runCatching { ServerSocket(0).use { it.localPort } }.getOrDefault(0)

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

    private fun serverEntries(app: Context): String {
        serverEntriesCache?.let { return it }
        val text = runCatching {
            app.assets.open("server_entries.txt").bufferedReader().use { it.readText().trim() }
        }.getOrDefault("")
        serverEntriesCache = text
        return text
    }

    private fun psiphonDir(app: Context): File = File(app.filesDir, "psiphon").apply { mkdirs() }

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

    internal fun handleSocksPort(gen: Int, port: Int) {
        if (gen != generation) return
        socksPort = port
        update { it.copy(socksPort = port) }
        CoreController.log("[psiphon] SOCKS-прокси на порту $port")
    }

    internal fun handleConnecting(gen: Int) {
        if (gen != generation) return
        CoreController.log("[psiphon] подключение…")
    }

    internal fun handleConnected(gen: Int) {
        if (gen != generation) return
        lock.withLock {
            connected = true
            signal.signalAll()
        }
    }

    internal fun handleExiting(gen: Int) {
        if (gen != generation) return
        val wasConnected: Boolean
        lock.withLock {
            exited = true
            wasConnected = connected
            connected = false
            signal.signalAll()
        }
        if (wasConnected && !cancelled) {
            CoreController.log("[psiphon] туннель остановился")
            update { it.copy(connected = false, error = "туннель остановился") }
            val callback = onLost
            if (callback != null) {
                Thread({ callback() }, "framecraft-psiphon-lost").apply { isDaemon = true }.start()
            }
        }
    }

    internal fun handleRegion(gen: Int, region: String) {
        if (gen != generation || region.isBlank()) return
        CoreController.log("[psiphon] регион выхода: $region (${PsiphonRegions.name(region)})")
        prefs?.edit()?.putString(KEY_EXIT_REGION, region.uppercase())?.apply()
        update { it.copy(exitRegion = region) }
    }

    internal fun handleRegions(gen: Int, regions: List<String>) {
        if (gen != generation || regions.isEmpty()) return
        val context = appContext
        if (context != null) PsiphonRegions.remember(context, regions)
        update { it.copy(availableRegions = regions.distinct().sorted()) }
    }

    internal fun handleClientAddress(gen: Int, address: String) {
        if (gen != generation || address.isBlank()) return
        CoreController.log("[psiphon] адрес выхода: $address")
        prefs?.edit()?.putString(KEY_EXIT_IP, address)?.apply()
    }

    internal fun handleHomepage(gen: Int, homepage: String) {
        if (gen != generation || homepage.isBlank()) return
        CoreController.log("[psiphon] домашняя страница: $homepage")
    }

    internal fun handleClientRegion(gen: Int, region: String) {
        if (gen != generation || region.isBlank()) return
        CoreController.log("[psiphon] клиентский регион: $region")
    }

    internal fun handleBytes(gen: Int, sent: Long, received: Long) {
        if (gen != generation) return
        if (sent <= 0 && received <= 0) return
        val totalTx = tx.addAndGet(sent.coerceAtLeast(0L))
        val totalRx = rx.addAndGet(received.coerceAtLeast(0L))
        Telemetry.onTorBytes(totalTx, totalRx)
    }

    internal fun handleDiagnostic(gen: Int, message: String) {
        if (gen != generation) return
        if (message.contains("s0 proxy accept error") &&
            (message.contains("0x03, not 0x01") || message.contains("command was 0x05"))
        ) return
        if (message.startsWith("ActiveTunnel:")) {
            val protocol = runCatching {
                org.json.JSONObject(message.substringAfter("ActiveTunnel:").trim()).optString("protocol")
            }.getOrDefault("")
            if (protocol.isNotBlank()) {
                activeProtocol = protocol
                update { it.copy(protocol = protocol) }
                CoreController.log("[psiphon] активный протокол: $protocol")
            }
            return
        }
        if (message.contains("inproxy: selected broker")) {
            inproxyInUse = true
        }
        if (message.contains("error", ignoreCase = true) || message.contains("warn", ignoreCase = true)) {
            CoreController.log("[psiphon] ${message.take(300)}")
        }
    }

    private fun log(text: String) {
        CoreController.log("[psiphon] $text")
    }

    private fun update(transform: (PsiphonUiState) -> PsiphonUiState) {
        lock.withLock {
            _state.value = transform(_state.value)
        }
    }
}
