package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.base.MirrlyEngine
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.proxy.LocalHttpProxy
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.initializeService() {
    FrameCraftVpnService.activeInstance = this
    FrameCraftVpnService.serviceRunning = true
    createChannel()
    MirrlyEngine.attachVpnProtector { fd -> FrameCraftVpnService.protectExternalFd(fd) }
    startProtectServer()
    registerNetworkCallback()
    registerIdleReceiver()
}

internal fun FrameCraftVpnService.handleStartCommand(intent: Intent?): Int {
    if (intent?.action == FrameCraftVpnService.ACTION_UNBLOCK) {
        blocking = false
        closeBlocker()
        stopSelf()
        return android.app.Service.START_NOT_STICKY
    }
    if (intent?.action == FrameCraftVpnService.ACTION_STOP) {
        ConnectionCooldown.arm()
        FrameCraftVpnService.setDesiredRunning(this, false)
        KeepAliveReceiver.cancelVpnRevive(this)
        userStopped = true
        stopping = true
        cancelReconnect()
        runCatching { DnsRouter.stop() }
        syncTgProxyOnVpnStop()
        val gen = lifecycleSeq.incrementAndGet()
        QuickTileService.requestSync(this)
        dispatchStop(gen, preserveError = false, allowKillSwitch = true)
        return android.app.Service.START_NOT_STICKY
    }
    userStopped = false
    FrameCraftVpnService.setDesiredRunning(this, true)
    cancelReconnect()
    val gen = lifecycleSeq.incrementAndGet()
    val notif = notification(UiText.get(R.string.ui_podklyuchenie))
    if (Build.VERSION.SDK_INT >= 34) {
        startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
        @Suppress("DEPRECATION")
        startForeground(NOTIF_ID, notif)
    }
    QuickTileService.requestSync(this)
    if (!control.isShutdown) {
        control.execute {
            if (userStopped || gen != lifecycleSeq.get()) return@execute
            runCatching { handleStart(gen) }.onFailure { t ->
                if (!userStopped && gen == lifecycleSeq.get()) {
                    fatal(t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
                }
            }
        }
    }
    return android.app.Service.START_STICKY
}

internal fun FrameCraftVpnService.shutdownService() {
    protectStopped = true
    runCatching { protectServer?.close() }
    protectServer = null
    if (FrameCraftVpnService.activeInstance === this) FrameCraftVpnService.activeInstance = null
    FrameCraftVpnService.serviceRunning = false
    QuickTileService.requestSync(this)
    val revive = !userStopped && FrameCraftVpnService.wasDesiredRunning(this) && currentSettings().keepConnected &&
        runCatching { VpnService.prepare(this) }.getOrNull() == null
    lifecycleSeq.incrementAndGet()
    stopping = true
    cancelReconnect()
    netCallback?.let { cb ->
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }
    netCallback = null
    idleReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
    idleReceiver = null
    blocking = false
    closeBlocker()
    runCatching { DnsRouter.stop() }
    runCatching { LocalHttpProxy.stop() }
    val preserve = CoreController.state.value.error.isNotBlank()
    if (!control.isShutdown) {
        runCatching {
            control.execute { runCatching { stopTunnel(preserve) } }
        }
    }
    control.shutdown()
    if (revive) {
        KeepAliveReceiver.scheduleVpnRevive(this, KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS)
    }
}

internal fun FrameCraftVpnService.handleRevoke() {
    userStopped = true
    stopping = true
    blocking = false
    cancelReconnect()
    closeBlocker()
    runCatching { DnsRouter.stop() }
    syncTgProxyOnVpnStop()
    FrameCraftVpnService.setDesiredRunning(this, false)
    KeepAliveReceiver.cancelVpnRevive(this)
    val gen = lifecycleSeq.incrementAndGet()
    dispatchStop(gen, preserveError = false, allowKillSwitch = false)
}

internal fun FrameCraftVpnService.handleTaskRemoved() {
    if (userStopped || !currentSettings().keepConnected) {
        userStopped = true
        stopping = true
        FrameCraftVpnService.setDesiredRunning(this, false)
        KeepAliveReceiver.cancelVpnRevive(this)
        cancelReconnect()
        runCatching { DnsRouter.stop() }
        val gen = lifecycleSeq.incrementAndGet()
        dispatchStop(gen, preserveError = false, allowKillSwitch = false)
    } else {
        KeepAliveReceiver.scheduleVpnRevive(this, KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS)
    }
}

internal fun FrameCraftVpnService.handleStart(gen: Long) {
    KeepAliveReceiver.cancelVpnRevive(this)
    closeBlocker()
    stopTunnel(preserveError = false)
    if (userStopped || gen != lifecycleSeq.get()) return
    stopping = false
    val cfg = FrameCraftStore(this).load()
    appSettings = cfg.settings
    acquireLocks(cfg.settings)
    if (cfg.settings.tgProxySyncVpn) syncTgProxyOnVpnStart()
    if (cfg.settings.netMode == "ray" || cfg.settings.netMode == "xray") {
        startXray(cfg)
        return
    }
    if (cfg.settings.netMode == "tor") {
        val tp = torProfileFor(cfg)
        if (tp == null) {
            fatal(UiText.get(R.string.ui_net_tor_profilya))
            return
        }
        startTor(tp, cfg)
        return
    }
    if (cfg.settings.netMode == "base") {
        startBaseModeDispatch(cfg)
        return
    }
    val vpnProfiles = cfg.profiles.filter { it.compatibleWithMode(cfg.settings.netMode) }
    val p = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
    val autoDns = cfg.settings.netMode == "dns" && cfg.settings.dnsAuto
    if (p == null && autoDns) {
        startDns(null, cfg)
        return
    }
    if (p == null) {
        fatal(UiText.get(R.string.ui_net_aktivnogo_profilya_40fe53))
        return
    }
    if (p.carrier == "tor") {
        startTor(p, cfg)
        return
    }
    if (p.protocol.equals("tots", ignoreCase = true)) {
        val effective = FrameCraftStore(this).effectiveProfile(p, cfg)
        startTots(effective, cfg)
        return
    }
    if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) {
        val effective = FrameCraftStore(this).effectiveProfile(p, cfg)
        if (NativeCarrierRegistry.isDnsProtocol(effective.protocol)) {
            startDns(effective, cfg)
        } else {
            startNativeCarrier(effective, cfg)
        }
        return
    }
    CoreController.start(this, p, 9000) { ip, dns, mtu ->
        openTun(cfg.settings.routing, ip, dns, mtu, cfg.settings.blockIPv6)
    }
    if (p.mode == "wg" && (p.carrier == "turn" || p.carrier == "direct")) {
        CoreController.onWgConf = { b64 -> openWgTun(p, b64) }
    }
    thread(name = "framecraft-core-watch", isDaemon = true) {
        while (!stopping && CoreController.isRunning()) { if (!sleepQuietly(1000)) return@thread }
        if (!stopping) {
            val err = CoreController.state.value.error.ifBlank { UiText.get(R.string.ui_yadro_ostanovilos) }
            fatal(err)
        }
    }
}

internal fun FrameCraftVpnService.dispatchStop(gen: Long, preserveError: Boolean, allowKillSwitch: Boolean) {
    if (control.isShutdown) return
    control.execute {
        runCatching { stopTunnel(preserveError) }
        val s = currentSettings()
        mainHandler.post {
            if (gen != lifecycleSeq.get() || !userStopped) return@post
            if (allowKillSwitch && s.killSwitch && startBlocker()) return@post
            stopSelf()
        }
    }
}
