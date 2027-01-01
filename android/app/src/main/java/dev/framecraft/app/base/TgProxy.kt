package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.PowerManager
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

object TgProxy {
    private val fallbackPorts = intArrayOf(1443, 1082, 1444, 1445, 1446, 1080, 1081, 1088, 10888)
    private val defaultPorts = (1443..1453) + (1080..1090) + fallbackPorts.toList()

    val available: Boolean get() = MirrlyEngine.available
    val unavailableReason: String get() = MirrlyEngine.loadError

    private val lock = Any()
    private val _status = MutableStateFlow(TgProxyStatus())
    val status: StateFlow<TgProxyStatus> = _status.asStateFlow()

    @Volatile var running: Boolean = false
        private set

    @Volatile var activePort: Int = 0
        private set

    @Volatile internal var activeHost: String = "127.0.0.1"
    @Volatile private var activeVerbose: Boolean = false
    @Volatile private var lastNetwork: EngineNetwork = EngineNetwork()

    private fun hostFor(s: AppSettings): String = if (s.tgProxyLan) "0.0.0.0" else "127.0.0.1"

    fun effectiveTls(s: AppSettings): Boolean = !s.tgProxyHttp80 && s.tgProxyTls

    private fun candidatePorts(preferred: Int): List<Int> =
        (listOf(preferred.coerceIn(1024, 65535)) + fallbackPorts.toList() + defaultPorts).distinct()

    private fun portIsFree(host: String, port: Int): Boolean = runCatching {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(host, port), 1)
        }
        true
    }.getOrDefault(false)

    fun currentNetwork(context: Context, generation: Long = PhysicalNetworkTracker.currentGeneration()): EngineNetwork {
        val (mobile, ipv6Only) = PhysicalNetworkTracker.detectActiveLink(context)
        val pm = context.getSystemService(PowerManager::class.java)
        val doze = pm?.isDeviceIdleMode == true
        val screenOn = (pm?.isInteractive ?: true) && !doze
        val powerSave = (pm?.isPowerSaveMode ?: false) || doze
        return EngineNetwork(
            isMobile = mobile,
            ipv6Only = ipv6Only,
            screenOn = screenOn,
            powerSave = powerSave,
            generation = generation.coerceAtLeast(1L),
        )
    }

    fun ensureSecret(settings: AppSettings, save: (String) -> Unit): String {
        val existing = TgProxySecret.normalize(settings.tgProxySecret)
        if (existing != null) {
            if (existing != settings.tgProxySecret) save(existing)
            return existing
        }
        return rotateSecret(save)
    }

    fun rotateSecret(save: (String) -> Unit): String {
        val secret = TgProxySecret.generate()
        save(secret)
        return secret
    }

    fun start(
        context: Context,
        s: AppSettings,
        secret: String,
        network: EngineNetwork = currentNetwork(context),
    ): Int = synchronized(lock) {
        startLocked(context.applicationContext ?: context, s, secret, network)
    }

    private fun startLocked(context: Context, s: AppSettings, secret: String, network: EngineNetwork): Int {
        val canonical = TgProxySecret.normalize(secret)
        if (canonical == null) {
            _status.value = _status.value.copy(running = false, starting = false, port = 0, error = UiText.get(R.string.ui_nekorrektnyy_sekret), message = UiText.get(R.string.ui_nekorrektnyy_sekret), updatedAtMs = System.currentTimeMillis())
            return MirrlyEngine.START_ERR_OTHER
        }
        val secret = canonical
        if (!MirrlyEngine.available) {
            val msg = UiText.get(R.string.ui_dvizhok_ne_rabotaet_2b0cba, MirrlyEngine.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) })
            running = false
            activePort = 0
            _status.value = _status.value.copy(
                running = false,
                starting = false,
                port = 0,
                message = msg,
                error = msg,
                link = "",
                updatedAtMs = System.currentTimeMillis(),
            )
            return MirrlyEngine.START_ERR_OTHER
        }
        val host = hostFor(s)
        if (running && activePort > 0 && isHealthy()) {
            val link = TgProxyLinks.buildLink(activePort, secret, effectiveTls(s), host)
            _status.value = _status.value.copy(
                running = true,
                starting = false,
                port = activePort,
                host = host,
                lan = s.tgProxyLan,
                http80 = s.tgProxyHttp80,
                message = UiText.get(R.string.ui_rabotaet_na, host, activePort),
                error = "",
                link = link,
                updatedAtMs = System.currentTimeMillis(),
            )
            return 0
        }
        val previousPort = activePort
        if (running || activePort > 0 || MirrlyEngine.isStarted) stopLocked()
        _status.value = _status.value.copy(
            running = false,
            starting = true,
            port = 0,
            host = host,
            lan = s.tgProxyLan,
            http80 = s.tgProxyHttp80,
            message = UiText.get(R.string.ui_zapusk_d7061b),
            error = "",
            link = "",
            updatedAtMs = System.currentTimeMillis(),
        )
        var chosen = 0
        var lastCode = MirrlyEngine.START_ERR_OTHER
        val preferredPort = if (previousPort in 1024..65535) previousPort else s.tgProxyPort
        for (port in candidatePorts(preferredPort)) {
            if (!portIsFree(host, port)) continue
            val rc = runCatching {
                MirrlyEngine.start(context, s, secret, host, port, network)
            }.getOrElse { MirrlyEngine.START_ERR_OTHER }
            lastCode = rc
            if (rc == MirrlyEngine.START_OK) {
                chosen = port
                break
            }
            runCatching { MirrlyEngine.stop() }
            if (rc != MirrlyEngine.START_ERR_ADDR_IN_USE) break
        }
        if (chosen > 0) {
            running = true
            activePort = chosen
            activeHost = host
            activeVerbose = s.tgProxyVerbose
            lastNetwork = network
            val link = TgProxyLinks.buildLink(chosen, secret, effectiveTls(s), host)
            _status.value = _status.value.copy(
                running = true,
                starting = false,
                port = chosen,
                host = host,
                lan = s.tgProxyLan,
                http80 = s.tgProxyHttp80,
                message = UiText.get(R.string.ui_rabotaet_na, host, chosen),
                error = "",
                link = link,
                updatedAtMs = System.currentTimeMillis(),
            )
            return 0
        }
        running = false
        activePort = 0
        val nativeError = MirrlyEngine.lastStartError()
        val message = nativeError.ifBlank { UiText.get(R.string.ui_ne_udalos_zapustit_kod, lastCode) }
        _status.value = _status.value.copy(
            running = false,
            starting = false,
            port = 0,
            host = host,
            lan = s.tgProxyLan,
            http80 = s.tgProxyHttp80,
            message = message,
            error = message,
            link = "",
            updatedAtMs = System.currentTimeMillis(),
        )
        return lastCode
    }

    fun restart(
        context: Context,
        s: AppSettings,
        secret: String,
        network: EngineNetwork = currentNetwork(context),
    ): Int = synchronized(lock) {
        _status.value = _status.value.copy(
            restarts = _status.value.restarts + 1,
            updatedAtMs = System.currentTimeMillis(),
        )
        stopLocked()
        startLocked(context.applicationContext ?: context, s, secret, network)
    }

    fun stop(): Int = synchronized(lock) { stopLocked() }

    private fun stopLocked(): Int {
        val wasActive = running || activePort > 0 || MirrlyEngine.isStarted
        val rc = if (wasActive) runCatching { MirrlyEngine.stop() }.getOrDefault(-1) else 0
        running = false
        activePort = 0
        activeHost = "127.0.0.1"
        activeVerbose = false
        _status.value = _status.value.copy(
            running = false,
            starting = false,
            port = 0,
            message = UiText.get(R.string.ui_ostanovlen_dea969),
            error = "",
            link = "",
            updatedAtMs = System.currentTimeMillis(),
        )
        return rc
    }

    fun applyLiveTuning(context: Context, s: AppSettings): Boolean {
        if (!running) return true
        val desiredHost = hostFor(s)
        if (desiredHost != activeHost || s.tgProxyVerbose != activeVerbose) return false
        val net = currentNetwork(context, lastNetwork.generation)
        val rc = MirrlyEngine.configure(context.applicationContext ?: context, s, net)
        if (rc == 0) {
            _status.value = _status.value.copy(
                host = desiredHost,
                lan = s.tgProxyLan,
                http80 = s.tgProxyHttp80,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        return rc == 0
    }

    fun isHealthy(timeoutMs: Int = 1000): Boolean {
        if (!running || activePort <= 0) return false
        val (mtPort, socksPort) = MirrlyQueries.listenPorts()
        if (mtPort <= 0 && socksPort <= 0) return false
        val stats = MirrlyQueries.statsJson()
        return stats.isNotBlank()
    }

    fun isHealthyStable(): Boolean {
        if (isHealthy()) return true
        runCatching { Thread.sleep(320L) }
        return isHealthy()
    }

    fun stats(): String = MirrlyEngine.stats()
    fun pushPowerTelemetry(context: Context) {
        if (running) MirrlyEngine.pushPowerTelemetry(context.applicationContext ?: context)
    }

    fun onNetworkHandover(context: Context, s: AppSettings, snapshot: PhysicalNetworkSnapshot) {
        if (!running) return
        val pm = context.getSystemService(PowerManager::class.java)
        val doze = pm?.isDeviceIdleMode == true
        val net = EngineNetwork(
            isMobile = snapshot.isMobile,
            ipv6Only = snapshot.ipv6Only,
            screenOn = (pm?.isInteractive ?: true) && !doze,
            powerSave = (pm?.isPowerSaveMode ?: false) || doze,
            generation = snapshot.generation,
        )
        lastNetwork = net
        MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_NETWORK_HANDOVER, net, s)
    }

    fun onNetworkOffline() {
        if (!running) return
        MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_NETWORK_OFFLINE, lastNetwork, AppSettings())
    }

    fun onScreenState(on: Boolean, powerSave: Boolean = false, s: AppSettings = AppSettings()) {
        if (!running) return
        val net = lastNetwork.copy(screenOn = on, powerSave = powerSave)
        lastNetwork = net
        MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_SCREEN_STATE, net, s)
    }

    fun onScreenWakeup(powerSave: Boolean, s: AppSettings) {
        if (!running) return
        val net = lastNetwork.copy(screenOn = true, powerSave = powerSave)
        lastNetwork = net
        MirrlyEngine.notifyLifecycle(MirrlyEngine.LIFECYCLE_SCREEN_WAKEUP, net, s)
    }

    fun onNetworkChanged() {
        if (!running) return
        MirrlyEngine.resetNetworkSockets()
    }

}
