package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore

internal fun FrameCraftVpnService.hybridFallback(reason: String): Boolean {
    val s = currentSettings()
    if (activeMode(s) != BaseModeCatalog.HYBRID || !s.hybridWarpFallback) return false
    if (hybridFallbackUsed || stopping || userStopped) return false
    hybridFallbackUsed = true
    CoreController.log(UiText.get(R.string.ui_mode_gibrid_base_ne_srabotal_avto_warp, reason))
    synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
    }
    baseOn = false
    watchdog?.interrupt()
    watchdog = null
    runCatching { BaseEngine.stop() }
    runCatching { tun?.close() }
    tun = null
    modeUnderlyingSystem = false
    val cfg = FrameCraftStore(this).load()
    startDirectMode(cfg, BaseModeCatalog.AUTOWARP)
    return true
}

internal fun FrameCraftVpnService.modeFallback(reason: String, from: String): Boolean {
    if (chainFallbackUsed || stopping || userStopped) return false
    val target = when (from) {
        BaseModeCatalog.AUTOWARP -> BaseModeCatalog.MASQUE
        BaseModeCatalog.MASQUE -> BaseModeCatalog.AUTOWARP
        else -> return false
    }
    chainFallbackUsed = true
    CoreController.log(UiText.get(R.string.ui_mode_ne_srabotal, BaseModeCatalog.label(from), reason, BaseModeCatalog.label(target)))
    synchronized(this) {
        baseSession += 1
        baseWatchSession = baseSession
    }
    modeOn = false
    masqueSession = false
    watchdog?.interrupt()
    watchdog = null
    runCatching { WarpEngine.stop() }
    runCatching { WarpEngine.stopMasque() }
    runCatching { tun?.close() }
    tun = null
    modeUnderlyingSystem = false
    val cfg = FrameCraftStore(this).load()
    when (target) {
        BaseModeCatalog.MASQUE -> startMasqueMode(cfg)
        else -> startDirectMode(cfg, target)
    }
    return true
}

internal fun FrameCraftVpnService.failDirectOrHybrid(mode: String, reason: String) {
    if (hybridFallback(reason)) return
    if (modeFallback(reason, mode)) return
    fatal(reason)
}

internal fun FrameCraftVpnService.failMasqueOrHybrid(reason: String) {
    if (hybridFallback(reason)) return
    if (modeFallback(reason, BaseModeCatalog.MASQUE)) return
    fatal(reason)
}

internal fun FrameCraftVpnService.failBaseOrHybrid(reason: String) {
    if (hybridFallback(reason)) return
    fatal(reason)
}

internal fun FrameCraftVpnService.openModeTun(
    sessionName: String,
    address: String,
    v6: String?,
    dns: List<String>,
    mtu: Int,
    cfg: dev.framecraft.app.data.AppConfig,
    virtualDns: Boolean = false,
    nonBlocking: Boolean = false,
    allowSelf: Boolean = false,
    ipv6: Boolean = true,
): ParcelFileDescriptor? {
    val builder = VpnService.Builder()
        .setSession(sessionName)
        .setMtu(mtu)
        .addAddress(address, 32)
    if (nonBlocking) runCatching { builder.setBlocking(false) }
    var useIpv6 = false
    if (ipv6) {
        val v6Addr = v6?.takeIf { it.isNotBlank() } ?: "fd00:7761:7270::2"
        runCatching {
            builder.addAddress(v6Addr, 128)
            useIpv6 = true
        }
    }
    addTunDnsServers(builder, dns, addRoutes = virtualDns)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            builder.setMetered(false)
            builder.allowFamily(android.system.OsConstants.AF_INET)
            if (useIpv6) builder.allowFamily(android.system.OsConstants.AF_INET6)
        }
    }
    val routing = appSettings?.routing ?: cfg.settings.routing
    applyRouting(builder, routing, tunnelIpv6 = useIpv6)
    val includeTargets = if (routing.mode == "include") {
        routing.packages.filter { it != packageName }.distinct()
    } else {
        emptyList()
    }
    if (includeTargets.isEmpty()) {
        if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
        runCatching { builder.addDisallowedApplication("com.android.vending") }
        runCatching { builder.addDisallowedApplication("com.android.captiveportallogin") }
        runCatching { builder.addDisallowedApplication("com.google.android.captiveportallogin") }
    }
    applyRoutingPackages(builder, routing, allowSelf)
    runCatching { builder.setUnderlyingNetworks(null) }
    val fd = runCatching { builder.establish() }.getOrNull()
    if (fd != null) modeUnderlyingSystem = true
    return fd
}
