package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.PsiphonSocksFront
import dev.framecraft.app.connect.PsiphonWarpBridge
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode
import kotlin.concurrent.thread

internal const val TOR_MTU = 8500
internal const val BASE_MTU = 1500
internal const val DELAY_FD_LISTEN_MS = 150L
internal const val NATIVE_FD_LISTEN_MS = 150L
internal const val CHANNEL = "framecraft_vpn"
internal const val NOTIF_ID = 42
internal const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
internal const val WAKE_LOCK_RENEW_MS = 5 * 60 * 1000L
internal const val LANTERN_VERIFY_TIMEOUT_MS = 60_000L
internal const val LANTERN_VERIFY_INTERVAL_MS = 1_000L
internal const val LANTERN_PROBE_TIMEOUT_MS = 5_000
internal val LANTERN_PROBE_URLS = listOf(
    "https://1.1.1.1/cdn-cgi/trace",
    "https://www.gstatic.com/generate_204",
)

internal fun FrameCraftVpnService.torProfileFor(cfg: dev.framecraft.app.data.AppConfig): Profile? {
    val activeBridge = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.carrier == "tor" }
    if (activeBridge != null) return activeBridge
    return if (cfg.settings.netMode == "tor") {
        Profile(
            name = "Tor",
            carrier = "tor",
            mode = "raw",
            torTransport = cfg.settings.torTransport,
            torBridges = cfg.settings.torBridges,
            torExit = cfg.settings.torExit,
        )
    } else {
        val vpn = cfg.profiles.filter { it.compatibleWithMode("tunnel") }
        vpn.firstOrNull { it.id == cfg.activeId } ?: vpn.firstOrNull()
    }
}

internal fun FrameCraftVpnService.startBaseModeDispatch(cfg: dev.framecraft.app.data.AppConfig) {
    thread(name = "framecraft-mode-dispatch", isDaemon = true) {
        try {
            val s = cfg.settings
            var mode = BaseModeCatalog.normalize(s.baseMode)
            if (mode == BaseModeCatalog.AUTO) {
                val known = setOf(
                    BaseModeCatalog.BASE,
                    BaseModeCatalog.AUTOWARP,
                    BaseModeCatalog.MASQUE,
                    BaseModeCatalog.HYBRID,
                    BaseModeCatalog.PSIPHON,
                    BaseModeCatalog.LANTERN,
                )
                val cached = s.modeAutoResult.takeIf { it in known }
                if (cached != null) {
                    CoreController.log(UiText.get(R.string.ui_mode_avto_proshlyy_vybor, BaseModeCatalog.label(cached)))
                    mode = cached
                } else {
                    CoreController.markConnecting(UiText.get(R.string.ui_avto), "base", "probe")
                    CoreController.log(UiText.get(R.string.ui_mode_avto_proverka_kanalov))
                    val wifi = BaseSmartPicker.isWifi(this)
                    val stored = BaseSmartPicker.storedId(s, wifi)
                    val strategy = resolveBaseStrategy(stored)
                        ?: BaseStrategies.candidates(this).firstOrNull { it.enabled && it.args.isNotEmpty() }
                    val service = this
                    val report = runCatching {
                        kotlinx.coroutines.runBlocking {
                            dev.framecraft.app.base.NetworkTestRunner.run(service, strategy, s.baseProbeHost.ifBlank { "www.youtube.com" })
                        }
                    }.getOrNull()
                    val picked = report?.modeRecommendation
                        ?.takeIf { it.isNotBlank() && it != BaseModeCatalog.AUTO }
                        ?: BaseModeCatalog.PSIPHON
                    val reason = report?.modeReason?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_bazovyy_rezhim_po_umolchaniyu)
                    FrameCraftStore(this).updateSettings { it.copy(modeAutoResult = picked, modeAutoReason = reason) }
                    report?.channels?.forEach { ch ->
                        CoreController.log(UiText.get(R.string.ui_mode_avto, ch.title, if (ch.ok) UiText.get(R.string.ui_ok_ms, ch.rttMs) else "FAIL", ch.detail))
                    }
                    CoreController.log(UiText.get(R.string.ui_mode_avto_vybral, BaseModeCatalog.label(picked), reason))
                    mode = picked
                }
            }
            if (stopping || userStopped) return@thread
            activeModeKey = mode
            when (mode) {
                BaseModeCatalog.AUTOWARP -> startDirectMode(cfg, BaseModeCatalog.AUTOWARP)
                BaseModeCatalog.AETHER -> startAetherMode(cfg)
                BaseModeCatalog.PROTON -> startProtonMode(cfg)
                BaseModeCatalog.MOZILLA -> startMozillaMode(cfg)
                BaseModeCatalog.PSIPHON -> startPsiphonMode(cfg)
                BaseModeCatalog.LANTERN -> startLanternMode(cfg)
                BaseModeCatalog.MASQUE -> startMasqueMode(cfg)
                else -> startBase(cfg)
            }
        } catch (t: Throwable) {
            if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_rezhim_ec1afb, t.message ?: t.javaClass.simpleName))
        }
    }
}

internal fun FrameCraftVpnService.activeMode(s: AppSettings): String =
    activeModeKey.ifBlank { BaseModeCatalog.normalize(s.baseMode) }

internal fun FrameCraftVpnService.masqueActive(): Boolean = modeOn && (masqueSession || psiphonWarp)

internal fun FrameCraftVpnService.stopPsiphonWarp() {
    LanternEngine.warpSocksPort = 0
    if (!psiphonWarp) return
    psiphonWarp = false
    runCatching { PsiphonWarpBridge.stop() }
}

internal fun FrameCraftVpnService.currentSettings(): AppSettings {
    val loaded = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
    if (loaded != null) appSettings = loaded
    return loaded ?: appSettings ?: AppSettings()
}

internal fun FrameCraftVpnService.cleanupNativeTun(fd: ParcelFileDescriptor? = null) {
    synchronized(nativeLock) {
        hevOn = false
        PsiphonSocksFront.stop()
        stopPsiphonWarp()
        runCatching { dev.framecraft.app.connect.RayWarpBridge.stop() }
        stopDnsHttpProxy()
        runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
        if (fd != null) {
            if (tun === fd) tun = null
            runCatching { fd.close() }
        } else {
            runCatching { tun?.close() }
            tun = null
        }
    }
}

internal fun FrameCraftVpnService.stopNativeSession() {
    synchronized(nativeLock) {
        hevOn = false
        PsiphonSocksFront.stop()
        stopPsiphonWarp()
        stopDnsHttpProxy()
        runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
        runCatching { CarrierManager.stop() }
        runCatching { tun?.close() }
        tun = null
        ProbeRunner.reset()
    }
}

internal fun FrameCraftVpnService.systemUnderlying(): Boolean =
    activeModeKey != BaseModeCatalog.MOZILLA &&
        activeModeKey != BaseModeCatalog.PSIPHON &&
        (modeUnderlyingSystem || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)

internal fun FrameCraftVpnService.applyUnderlying(builder: VpnService.Builder) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { builder.setUnderlyingNetworks(null) }
        return
    }
    val n = defaultNetwork ?: physicalNetwork() ?: return
    defaultNetwork = n
    runCatching { builder.setUnderlyingNetworks(arrayOf(n)) }
}

internal fun FrameCraftVpnService.sleepQuietly(ms: Long): Boolean = try {
    Thread.sleep(ms)
    true
} catch (_: InterruptedException) {
    false
}

internal fun FrameCraftVpnService.syncTgProxyOnVpnStart() {
    FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = true) }
    TgProxyService.start(this)
}

internal fun FrameCraftVpnService.syncTgProxyOnVpnStop() {
    val enabled = runCatching { FrameCraftStore(this).load().settings.tgProxySyncVpn }.getOrDefault(false)
    if (!enabled) return
    FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) }
    TgProxyService.stop(this)
}
