package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.QuickTileService
import java.util.concurrent.Executors

class TgProxyRunner(
    private val context: TgProxyService,
    private val isActive: () -> Boolean,
    private val isEnabled: () -> Boolean,
    private val settings: () -> AppSettings,
    private val screenOn: () -> Boolean,
    private val onAutoStop: () -> Unit,
) {
    private val ops = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tg-proxy-ops").apply { isDaemon = true }
    }
    private val opLock = Any()
    private var opPending = false
    private var forceRestartPending = false
    private var opTaskQueued = false
    private var lastAttemptAt = 0L
    private var failCount = 0
    private var idleSince = 0L

    fun requestEnsure(forceRestart: Boolean, reason: String) {
        val shouldQueue: Boolean
        synchronized(opLock) {
            opPending = true
            if (forceRestart) forceRestartPending = true
            shouldQueue = !opTaskQueued
            if (shouldQueue) opTaskQueued = true
        }
        if (!shouldQueue) return
        runCatching {
            ops.execute {
                while (true) {
                    var stop = false
                    var restart = false
                    synchronized(opLock) {
                        if (!opPending) {
                            opTaskQueued = false
                            stop = true
                        } else {
                            opPending = false
                            restart = forceRestartPending
                            forceRestartPending = false
                        }
                    }
                    if (stop) break
                    ensureProxy(restart, reason)
                }
            }
        }.onFailure {
            synchronized(opLock) { opTaskQueued = false }
        }
    }

    fun resetIdle() {
        idleSince = 0L
    }

    fun stopEngine() {
        runCatching {
            ops.execute { runCatching { TgProxy.stop() } }
        }.onFailure {
            runCatching { TgProxy.stop() }
        }
    }

    fun shutdown() {
        ops.shutdownNow()
    }

    private fun ensureProxy(forceRestart: Boolean, reason: String) {
        if (!isActive()) return
        if (!isEnabled()) {
            onAutoStop()
            return
        }
        if (!TgProxy.available) {
            val why = TgProxy.unavailableReason.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_oshibka_dvizhok_ne_rabotaet, why))
            TgProxyNotify.update(context, UiText.get(R.string.ui_dvizhok_telegram_servisa_ne_rabotaet, why))
            return
        }
        if (!forceRestart && TgProxy.isHealthyStable()) {
            failCount = 0
            val endpoint = "${TgProxy.status.value.host}:${TgProxy.activePort}"
            TgProxyNotify.update(context, UiText.get(R.string.ui_telegram_servis_rabotaet, endpoint))
            return
        }
        if (!forceRestart) {
            runCatching { Thread.sleep(700L) }
            if (!isActive()) return
            if (TgProxy.isHealthyStable()) {
                failCount = 0
                val endpoint = "${TgProxy.status.value.host}:${TgProxy.activePort}"
                TgProxyNotify.update(context, UiText.get(R.string.ui_telegram_servis_rabotaet, endpoint))
                return
            }
        }
        val now = System.currentTimeMillis()
        if (!forceRestart) {
            val cooldown = if (failCount <= 0) 3000L else minOf(60_000L, 3000L * (1L shl failCount.coerceAtMost(4)))
            if (now - lastAttemptAt < cooldown) return
        }
        lastAttemptAt = now
        val s = settings()
        val secret = TgProxy.ensureSecret(s) { value ->
            FrameCraftStore(context).updateSettings { it.copy(tgProxySecret = value) }
        }
        if (!isActive()) return
        val effective = s.copy(tgProxySecret = secret)
        val network = TgProxy.currentNetwork(
            context,
            maxOf(PhysicalNetworkTracker.currentGeneration(), MirrlyEngine.currentGeneration.coerceAtLeast(1L)),
        )
        val rc = if (forceRestart) {
            TgProxy.restart(context, effective, secret, network)
        } else {
            TgProxy.start(context, effective, secret, network)
        }
        if (rc == 0) {
            failCount = 0
            idleSince = 0L
            val endpoint = "${TgProxy.status.value.host}:${TgProxy.activePort}"
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_servis_zapuschen, endpoint, reason))
            TgProxyNotify.update(context, UiText.get(R.string.ui_telegram_servis_rabotaet, endpoint))
            TgProxy.pushPowerTelemetry(context)
            QuickTileService.requestSync(context)
        } else {
            failCount++
            val err = TgProxy.status.value.error.ifBlank { UiText.get(R.string.ui_kod, rc) }
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_oshibka_zapuska, err))
            TgProxyNotify.update(context, UiText.get(R.string.ui_oshibka_telegram_servisa, err))
        }
    }

    fun maybeAutoStopIdle(): Boolean {
        val s = settings()
        if (!s.tgProxyAutoStop) {
            idleSince = 0L
            return false
        }
        val activeConnections = runCatching { TgProxyStats.parse(TgProxy.stats())?.active ?: 0L }.getOrDefault(0L)
        if (screenOn() || activeConnections > 0L) {
            idleSince = 0L
            return false
        }
        val now = System.currentTimeMillis()
        if (idleSince == 0L) {
            idleSince = now
            return false
        }
        if (now - idleSince < IDLE_AUTOSTOP_MS) return false
        CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_avtomaticheskaya_ostanovka_po_prosto))
        FrameCraftStore(context).updateSettings { it.copy(tgProxyEnabled = false) }
        onAutoStop()
        return true
    }

    companion object {
        private const val IDLE_AUTOSTOP_MS = 15 * 60_000L
    }
}
