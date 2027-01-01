package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LocalServerSocket
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseCatalog
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseProbe
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.base.MirrlyEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.ProtonConfigBuilder
import dev.framecraft.app.connect.ProtonProbe
import dev.framecraft.app.connect.ProtonProtocol
import dev.framecraft.app.connect.ProtonServer
import dev.framecraft.app.connect.ProtonService
import dev.framecraft.app.connect.PsiphonService
import dev.framecraft.app.connect.PsiphonSocksFront
import dev.framecraft.app.connect.PsiphonWarpBridge
import dev.framecraft.app.connect.LanternApi
import dev.framecraft.app.connect.LanternEngine
import dev.framecraft.app.connect.LanternTunHandoff
import dev.framecraft.app.connect.LanternTunRequest
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.connect.AetherEngine
import dev.framecraft.app.carrier.TotsSession
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.RoutingPresets
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayProbeSelector
import dev.framecraft.app.xray.XrayRuntime
import dev.framecraft.app.xray.XraySession
import dev.framecraft.app.xray.XrayStore
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.network.SystemDnsPolicy
import dev.framecraft.app.proxy.LocalHttpProxy
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class FrameCraftVpnService : VpnService(), MasqueServiceCallback {
    private var tun: ParcelFileDescriptor? = null
    private var bridge: TunBridge? = null
    @Volatile private var hevOn = false
    @Volatile private var aetherLaunch: AetherEngine.Launch? = null
    @Volatile private var baseOn = false
    @Volatile private var modeOn = false
    @Volatile private var masqueSession = false
    @Volatile private var psiphonWarp = false
    @Volatile private var stopping = false
    @Volatile private var networkDown = false
    @Volatile private var reconnecting = false
    private var torProfile: Profile? = null
    private var watchdog: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val networkLock = Any()
    @Volatile private var defaultNetwork: Network? = null
    @Volatile private var lastNetKey = ""
    @Volatile private var lastLinkKey = ""
    @Volatile private var screenOffAt = 0L
    @Volatile private var netGen = 0
    @Volatile private var underlyingGen = 1L
    @Volatile private var modeUnderlyingSystem = false
    @Volatile private var hybridFallbackUsed = false
    @Volatile private var chainFallbackUsed = false
    @Volatile private var hybridEnrollStarted = false
    @Volatile private var activeModeKey = ""
    private val reconnectGen = java.util.concurrent.atomic.AtomicLong(0L)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lockRenew: Thread? = null
    private var reconnectThread: Thread? = null
    private var idleReceiver: BroadcastReceiver? = null
    private var protectServer: LocalServerSocket? = null
    private var protectThread: Thread? = null
    @Volatile private var protectStopped = false
    private var appSettings: AppSettings? = null
    @Volatile private var userStopped = false
    private var reconnectAttempt = 0
    private var blockerTun: ParcelFileDescriptor? = null
    @Volatile private var blocking = false
    @Volatile private var totsSession: TotsSession? = null
    @Volatile private var xraySession: XraySession? = null
    @Volatile private var xrayAlive = -1
    @Volatile private var xrayProbeFailures = 0
    @Volatile private var xrayForceRefresh = false
    @Volatile private var baseActiveId = ""
    @Volatile private var baseRotating = false
    @Volatile private var baseRotateFailedAt = 0L
    @Volatile private var baseSession = 0
    @Volatile private var baseWatchSession = 0
    @Volatile private var lanternHealthRecovery = false
    @Volatile private var lanternVerified = false
    @Volatile private var lanternDeaths = 0
    @Volatile private var dnsActiveId = ""
    @Volatile private var dnsSession = 0
    @Volatile private var dnsRotating = false
    private val control = Executors.newSingleThreadExecutor { r ->
        Thread(r, "framecraft-service-control").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleSeq = AtomicLong(0L)
    private val nativeLock = Any()

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        serviceRunning = true
        createChannel()
        MirrlyEngine.attachVpnProtector { fd -> protectExternalFd(fd) }
        startProtectServer()
        registerNetworkCallback()
        registerIdleReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UNBLOCK) {
            blocking = false
            closeBlocker()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            ConnectionCooldown.arm()
            setDesiredRunning(this, false)
            KeepAliveReceiver.cancelVpnRevive(this)
            userStopped = true
            stopping = true
            cancelReconnect()
            runCatching { DnsRouter.stop() }
            syncTgProxyOnVpnStop()
            val gen = lifecycleSeq.incrementAndGet()
            QuickTileService.requestSync(this)
            dispatchStop(gen, preserveError = false, allowKillSwitch = true)
            return START_NOT_STICKY
        }
        userStopped = false
        setDesiredRunning(this, true)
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
        return START_STICKY
    }

    private fun handleStart(gen: Long) {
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

    private fun dispatchStop(gen: Long, preserveError: Boolean, allowKillSwitch: Boolean) {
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

    private fun torProfileFor(cfg: dev.framecraft.app.data.AppConfig): Profile? {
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

    private fun startBaseModeDispatch(cfg: dev.framecraft.app.data.AppConfig) {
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
                        val report = runCatching {
                            kotlinx.coroutines.runBlocking {
                                dev.framecraft.app.base.NetworkTestRunner.run(this@FrameCraftVpnService, strategy, s.baseProbeHost.ifBlank { "www.youtube.com" })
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

    private fun activeMode(s: AppSettings): String =
        activeModeKey.ifBlank { BaseModeCatalog.normalize(s.baseMode) }

    private fun masqueActive(): Boolean = modeOn && (masqueSession || psiphonWarp)

    private fun stopPsiphonWarp() {
        LanternEngine.warpSocksPort = 0
        if (!psiphonWarp) return
        psiphonWarp = false
        runCatching { PsiphonWarpBridge.stop() }
    }

    private fun hybridFallback(reason: String): Boolean {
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

    private fun modeFallback(reason: String, from: String): Boolean {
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

    private fun failDirectOrHybrid(mode: String, reason: String) {
        if (hybridFallback(reason)) return
        if (modeFallback(reason, mode)) return
        fatal(reason)
    }

    private fun failMasqueOrHybrid(reason: String) {
        if (hybridFallback(reason)) return
        if (modeFallback(reason, BaseModeCatalog.MASQUE)) return
        fatal(reason)
    }

    private fun failBaseOrHybrid(reason: String) {
        if (hybridFallback(reason)) return
        fatal(reason)
    }

    private fun openModeTun(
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
        val builder = Builder()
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

    private fun startDirectMode(cfg: dev.framecraft.app.data.AppConfig, mode: String) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        val label = ModeSecrets.loadAwgConfig(this)?.label?.takeIf { it.isNotBlank() } ?: UiText.get(R.string.ui_avto_warp)
        thread(name = "framecraft-$mode", isDaemon = true) {
            try {
                CoreController.markConnecting(label, mode, "warp")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                val custom = ModeSecrets.loadAwgConfig(this)
                val identity = ModeSecrets.loadWarpIdentity(this)?.takeIf { it.isValid() }
                    ?: if (custom != null) {
                        WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
                    } else {
                        CoreController.log(UiText.get(R.string.ui_mode_poluchenie_klyucha_warp))
                        val enrolled = WarpEngine.enroll(this, android.os.Build.MODEL ?: "Android")
                            .getOrElse { error(UiText.get(R.string.ui_avto_warp_982192, it.message ?: UiText.get(R.string.ui_registratsiya_ne_udalas))) }
                        ModeSecrets.saveWarpIdentity(this, enrolled)
                        enrolled
                    }
                if (baseStale(session)) return@thread
                dev.framecraft.app.connect.WarpBackgroundScan.maybeStart(this, s)
                val payload = DirectModeConfigBuilder.build(
                    identity,
                    custom,
                    s,
                    BaseModeCatalog.AUTOWARP,
                    dev.framecraft.app.connect.WarpEndpoints.load(this),
                    dev.framecraft.app.connect.ModeSecrets.loadWarpScanProfile(this),
                )
                val netKey = runCatching {
                    dev.framecraft.app.base.autopilot.AutopilotAnalyzer.networkKey(this, !dev.framecraft.app.base.BaseSmartPicker.isWifi(this))
                }.getOrDefault("default")
                payload.put("networkKey", netKey)
                payload.put("phaseCachePath", java.io.File(filesDir, "warp_phase_cache.json").absolutePath)
                val endpoint = payload.optString("endpoint")
                val address = payload.optString("addressV4", "172.16.0.2").substringBefore('/').ifBlank { "172.16.0.2" }
                val v6 = payload.optString("addressV6").takeIf { it.isNotBlank() }
                val mtu = payload.optInt("mtu", 1280).coerceIn(576, 1500)
                val customDns = custom?.dns
                    ?.filter { v6 != null || !it.contains(':') }
                    ?.takeIf { it.isNotEmpty() }
                val dns = customDns ?: BaseModeCatalog.dnsServersFor(s.warpDnsPreset)
                val fd = openModeTun("FrameCraft $label", address, v6, dns, mtu, cfg, allowSelf = true, ipv6 = v6 != null)
                if (fd == null) {
                    if (!baseStale(session)) failDirectOrHybrid(mode, UiText.get(R.string.ui_tun_ne_podnyalsya, label))
                    return@thread
                }
                tun = fd
                onTunUp()
                if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
                if (baseStale(session)) return@thread
                val sock = CoreController.tunSockPath(this)
                var lastTx = 0L
                var lastRx = 0L
                var lastStatAt = 0L
                var lastLogAt = 0L
                var handshakeOk = false
                var phaseText = UiText.get(R.string.ui_faza_0)
                var endpointSeen = endpoint
                val handshakeSeen = java.util.concurrent.atomic.AtomicBoolean(false)
                val started = WarpEngine.startDirect(this, payload.toString(), sock) { line ->
                    when {
                        line.startsWith("STATS|") -> {
                            val fields = line.removePrefix("STATS|").split(' ').mapNotNull { part ->
                                val i = part.indexOf('=')
                                if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
                            }.toMap()
                            val tx = fields["tx"]?.toLongOrNull() ?: 0L
                            val rx = fields["rx"]?.toLongOrNull() ?: 0L
                            val hs = fields["hs"]?.toLongOrNull() ?: 0L
                            if (hs > 0) {
                                handshakeOk = true
                                handshakeSeen.set(true)
                            }
                            val now = System.currentTimeMillis()
                            val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
                            val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                            val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                            lastTx = tx
                            lastRx = rx
                            lastStatAt = now
                            Telemetry.onTorBytes(tx, rx)
                            if (handshakeOk) ProbeRunner.onEngineStats(true, downMbps = down, upMbps = up)
                            if (now - lastLogAt >= 10_000L) {
                                lastLogAt = now
                                CoreController.log(
                                    UiText.get(R.string.ui_mode_obrabotka_tx_rx, label, tx, rx, if (handshakeOk) "handshake OK" else "handshake…", phaseText, endpointSeen),
                                )
                            }
                        }
                        line.startsWith("HANDSHAKE|") -> {
                            handshakeOk = true
                            handshakeSeen.set(true)
                            CoreController.log(UiText.get(R.string.ui_mode_rukopozhatie_ok, label))
                            ProbeRunner.onEngineStats(true)
                        }
                        line.startsWith("PHASE|") -> {
                            val parts = line.split('|')
                            phaseText = UiText.get(R.string.ui_faza, parts.getOrNull(1).orEmpty())
                            endpointSeen = parts.getOrNull(2).orEmpty().ifBlank { endpointSeen }
                            CoreController.log("[mode] $label: $phaseText · $endpointSeen")
                        }
                        line.startsWith("OK|") -> CoreController.log("[mode] $label: ${line.removePrefix("OK|")}")
                        line.startsWith("LOG|") -> CoreController.log("[mode] $label: ${line.removePrefix("LOG|")}")
                        else -> CoreController.log("[mode] $label: $line")
                    }
                }
                if (started.isFailure) {
                    if (!baseStale(session)) failDirectOrHybrid(mode, "$label: ${started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_modul_ne_zapustilsya)}")
                    return@thread
                }
                if (!CoreController.serveTunFd(sock, fd) { !WarpEngine.isRunning() }) {
                    val detail = WarpEngine.lastDirectOutput()
                    WarpEngine.stop()
                    if (!baseStale(session)) {
                        failDirectOrHybrid(mode, UiText.get(R.string.ui_tun_fd_ne_doshel_do_modulya, label) + if (detail.isNotBlank()) " · $detail" else "")
                    }
                    return@thread
                }
                if (stopping || baseStale(session)) {
                    WarpEngine.stop()
                    return@thread
                }
                CoreController.log(UiText.get(R.string.ui_mode_ozhidanie_rukopozhatiya, label, endpoint))
                val handshakeDeadline = System.currentTimeMillis() + 18_000L
                while (!handshakeSeen.get() && System.currentTimeMillis() < handshakeDeadline &&
                    !stopping && !baseStale(session) && WarpEngine.isRunning()
                ) {
                    sleepQuietly(200L)
                }
                if (stopping || baseStale(session)) {
                    WarpEngine.stop()
                    return@thread
                }
                if (!handshakeSeen.get()) {
                    val detail = WarpEngine.lastDirectOutput()
                    WarpEngine.stop()
                    failDirectOrHybrid(mode, UiText.get(R.string.ui_net_rukopozhatiya, label) + if (detail.isNotBlank()) " · $detail" else "")
                    return@thread
                }
                modeOn = true
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                CoreController.setTunReady(address, dns.firstOrNull().orEmpty(), mtu)
                updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, label))
                CoreController.log(UiText.get(R.string.ui_mode_podklyuchen, label, endpointSeen, address))
                AutoProbe.run(s)
                watchdog = thread(name = "framecraft-mode-watch", isDaemon = true) {
                    while (!stopping && modeOn && !baseStale(session) && WarpEngine.isRunning()) {
                        if (!sleepQuietly(1500)) break
                    }
                    if (!stopping && !baseStale(session) && !userStopped && modeOn && !WarpEngine.isRunning()) {
                        fatal(UiText.get(R.string.ui_ostanovilsya, label))
                    }
                }
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log(UiText.get(R.string.ui_mode_oshibka, label, message))
                if (!baseStale(session)) failDirectOrHybrid(mode, "$label: $message")
            }
        }
    }

    private fun startAetherMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-aether", isDaemon = true) {
            try {
                CoreController.markConnecting("Aether", BaseModeCatalog.AETHER, "aether")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                if (!AetherEngine.available(this)) error(UiText.get(R.string.ui_aether_modul_ne_ustanovlen))
                val port = AetherEngine.reservePort()
                val launch = AetherEngine.start(this, s, port) { line ->
                    val clean = line.trim().take(300)
                    if (clean.isNotEmpty()) CoreController.log("[aether] $clean")
                }.getOrElse { error("Aether: ${it.message ?: UiText.get(R.string.ui_ne_zapustilsya)}") }
                aetherLaunch = launch
                var ready = false
                val deadline = System.currentTimeMillis() + 90_000L
                while (!stopping && !baseStale(session) && launch.process.isAlive && System.currentTimeMillis() < deadline) {
                    if (AetherEngine.socksReady(port)) {
                        ready = true
                        break
                    }
                    sleepQuietly(300L)
                }
                if (baseStale(session) || stopping) {
                    AetherEngine.stop(launch)
                    return@thread
                }
                if (!ready) {
                    AetherEngine.stop(launch)
                    error(UiText.get(R.string.ui_aether_socks_ne_podnyalsya))
                }
                CoreController.updatePipeline(provider = PipelineStepState.OK)
                val opened = openAetherTun(cfg, port)
                if (opened.isFailure) {
                    AetherEngine.stop(launch)
                    aetherLaunch = null
                    if (!baseStale(session)) error("Aether: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                    return@thread
                }
                modeOn = true
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                updateNotification(UiText.get(R.string.ui_aether_podklyuchen))
                CoreController.log(UiText.get(R.string.ui_mode_aether_podklyuchen_socks_127_0_0_1, port))
                AutoProbe.run(s, port)
                startAetherWatchdog(session)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                AetherEngine.stop(aetherLaunch)
                aetherLaunch = null
                if (!baseStale(session) && !stopping && !userStopped) fatal(message)
            }
        }
    }

    private fun openAetherTun(cfg: AppConfig, socksPort: Int): Result<Unit> = synchronized(nativeLock) {
        if (tun != null || stopping) {
            return@synchronized Result.failure(
                if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
            )
        }
        val mtu = BASE_MTU
        val routing = cfg.settings.routing
        val builder = Builder()
            .setSession("FrameCraft Aether")
            .setMtu(mtu)
            .addAddress("198.18.0.1", 32)
        addTunDnsServers(builder, listOf("198.18.0.2"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
            }
        }
        applyRouting(builder, routing)
        runCatching { builder.addDisallowedApplication(packageName) }
        runCatching { builder.addDisallowedApplication("com.android.vending") }
        applyRoutingPackages(builder, routing)
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
        } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
        tun = fd
        onTunUp()
        hevOn = false
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        if (stopping || userStopped) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        dev.framecraft.app.tor.HevTunnel.ensure(this)
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu),
                fd.fd,
            )
        }.getOrElse { e ->
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_ne_zapustilsya, e.message ?: e.javaClass.simpleName)))
        }
        if (rc != 0) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_vernul_kod, rc)))
        }
        hevOn = true
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
        CoreController.log(UiText.get(R.string.ui_aether_tun_gotov_mtu, mtu))
        startTorStats()
        Result.success(Unit)
    }

    private fun startAetherWatchdog(session: Int) {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-aether-watch", isDaemon = true) {
            while (!stopping && modeOn && !baseStale(session) && hevOn) {
                if (!sleepQuietly(3000)) break
                val launch = aetherLaunch ?: break
                if (!launch.process.isAlive) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_aether_protsess_ostanovilsya))
                    break
                }
                val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
                if (!hevAlive) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_aether_soedinenie_ostanovilos))
                    break
                }
            }
        }
    }


    private fun startMozillaMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-mozilla", isDaemon = true) {
            try {
                CoreController.markConnecting("Guardian", BaseModeCatalog.MOZILLA, "mozilla")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                MozillaService.ensureStarted(this).getOrElse {
                    error("Guardian: ${it.message ?: UiText.get(R.string.ui_dvizhok_ne_zapustilsya)}")
                }
                if (baseStale(session) || stopping) return@thread
                CoreController.updatePipeline(provider = PipelineStepState.OK)
                val state = MozillaService.connectVpn(this, s).getOrElse {
                    error("Guardian: ${it.message ?: UiText.get(R.string.ui_podklyuchenie_ne_udalos)}")
                }
                if (baseStale(session) || stopping) {
                    MozillaService.disconnectVpn()
                    return@thread
                }
                val socksPort = MozillaService.socksPort()
                if (socksPort <= 0) error(UiText.get(R.string.ui_guardian_socks_ne_zapuschen))
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                val opened = openMozillaTun(cfg, socksPort)
                if (opened.isFailure) {
                    MozillaService.disconnectVpn()
                    if (!baseStale(session)) error("Guardian: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                    return@thread
                }
                modeOn = true
                updateNotification(UiText.get(R.string.ui_guardian_podklyuchen))
                val transport = state.engine.transport.ifBlank { state.config.transport }
                CoreController.log(UiText.get(R.string.ui_mode_guardian_podklyuchen_socks_127_0_0_1, socksPort, transport))
                AutoProbe.run(s, socksPort)
                startMozillaWatchdog(session)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                MozillaService.disconnectVpn()
                if (!baseStale(session) && !stopping && !userStopped) {
                    fatal(if (message.startsWith("Guardian")) message else "Guardian: $message")
                }
            }
        }
    }

    private fun openMozillaTun(
        cfg: AppConfig,
        socksPort: Int,
        sessionName: String = "FrameCraft Guardian",
        tag: String = "guardian",
        startStats: Boolean = true,
    ): Result<Unit> {
        val fd = establishMozillaTun(cfg, sessionName).getOrElse { return Result.failure(it) }
        return startMozillaEngine(fd, socksPort, tag, BASE_MTU, startStats)
    }

    private fun establishMozillaTun(
        cfg: AppConfig,
        sessionName: String,
        extraDns: List<String> = emptyList(),
    ): Result<ParcelFileDescriptor> = synchronized(nativeLock) {
        if (tun != null || stopping) {
            return@synchronized Result.failure(
                if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
            )
        }
        val mtu = BASE_MTU
        val routing = cfg.settings.routing
        val builder = Builder()
            .setSession(sessionName)
            .setMtu(mtu)
            .addAddress("172.19.0.1", 30)
        addTunDnsServers(builder, listOf("172.19.0.2") + extraDns)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
            }
        }
        applyRouting(builder, routing)
        runCatching { builder.addDisallowedApplication(packageName) }
        runCatching { builder.addDisallowedApplication("com.android.vending") }
        applyRoutingPackages(builder, routing)
        val underlying = defaultNetwork ?: physicalNetwork()
        if (underlying != null) {
            defaultNetwork = underlying
            runCatching { builder.setUnderlyingNetworks(arrayOf(underlying)) }
        } else {
            applyUnderlying(builder)
        }
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
        } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
        tun = fd
        onTunUp()
        hevOn = false
        Result.success(fd)
    }

    private fun startMozillaEngine(
        fd: ParcelFileDescriptor,
        socksPort: Int,
        tag: String,
        mtu: Int,
        startStats: Boolean,
    ): Result<Unit> = synchronized(nativeLock) {
        if (stopping || userStopped) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        if (tun !== fd) {
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_zakryt)))
        }
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        if (stopping || userStopped) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        dev.framecraft.app.tor.HevTunnel.ensure(this)
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu, mozilla = true, pipeline = tag != "psiphon", udpOverTcp = tag == "psiphon"),
                fd.fd,
            )
        }.getOrElse { e ->
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_ne_zapustilsya, e.message ?: e.javaClass.simpleName)))
        }
        if (rc != 0) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_vernul_kod, rc)))
        }
        hevOn = true
        CoreController.setTunReady("172.19.0.1", dns = "172.19.0.2", mtu = mtu)
        CoreController.log(UiText.get(R.string.ui_tun_gotov_mtu, tag, mtu))
        if (startStats) startTorStats()
        Result.success(Unit)
    }

    private fun notifyMozillaNetwork(connected: Boolean) {
        thread(name = "framecraft-mozilla-net", isDaemon = true) {
            runCatching { MozillaService.notifyNetwork(this@FrameCraftVpnService, connected) }
        }
    }

    private fun startMozillaWatchdog(session: Int) {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-mozilla-watch", isDaemon = true) {
            while (!stopping && modeOn && !baseStale(session) && hevOn) {
                if (!sleepQuietly(3000)) break
                if (!MozillaService.processAlive()) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_guardian_protsess_ostanovilsya))
                    break
                }
                val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
                if (!hevAlive) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_guardian_soedinenie_ostanovilos))
                    break
                }
            }
        }
    }

    private fun startPsiphonMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-psiphon", isDaemon = true) {
            var tunFd: ParcelFileDescriptor? = null
            var active = false
            try {
                CoreController.markConnecting("Psiphon", BaseModeCatalog.PSIPHON, "psiphon")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                CoreController.updatePipeline(provider = PipelineStepState.OK)
                val chainWarp = s.psiphonViaWarp
                val established = establishMozillaTun(
                    cfg,
                    "FrameCraft Psiphon",
                    if (chainWarp) emptyList() else listOf("1.1.1.1", "8.8.8.8"),
                )
                val fd = established.getOrElse {
                    error("Psiphon: ${it.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                }
                tunFd = fd
                if (baseStale(session) || stopping || userStopped) {
                    PsiphonService.stop()
                    return@thread
                }
                var psiphonSettings = s
                if (chainWarp) {
                    val warpPort = PsiphonWarpBridge.start(this, s, this).getOrElse {
                        error("Psiphon WARP: ${it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_kanal_ne_podnyalsya)}")
                    }
                    psiphonWarp = true
                    psiphonSettings = s.copy(psiphonUpstreamProxy = "127.0.0.1:$warpPort")
                    CoreController.log(UiText.get(R.string.ui_psiphon_kanal_warp_masque_socks_127_0_0_1, warpPort))
                }
                CoreController.log(UiText.get(R.string.ui_psiphon_zapusk_kanala))
                PsiphonService.connect(this, psiphonSettings) {}.getOrElse {
                    error(it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_psiphon_podklyuchenie_ne_udalos))
                }
                if (baseStale(session) || stopping || userStopped) {
                    PsiphonService.stop()
                    return@thread
                }
                val socksPort = PsiphonService.socksPort()
                if (socksPort <= 0) error(UiText.get(R.string.ui_psiphon_socks_port_ne_poluchen))
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                val frontPort = PsiphonSocksFront.start(socksPort)
                val enginePort = if (frontPort > 0) frontPort else socksPort
                val started = startMozillaEngine(fd, enginePort, "psiphon", BASE_MTU, startStats = false)
                if (started.isFailure) {
                    error("Psiphon: ${started.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                }
                active = true
                modeOn = true
                updateNotification(UiText.get(R.string.ui_psiphon_podklyuchen))
                CoreController.log(UiText.get(R.string.ui_mode_psiphon_podklyuchen_socks_127_0_0_1, socksPort))
                AutoProbe.run(s, socksPort)
                startPsiphonWatchdog(session)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                PsiphonSocksFront.stop()
                PsiphonService.stop()
                stopPsiphonWarp()
                if (!baseStale(session) && !stopping && !userStopped) {
                    fatal(if (message.startsWith("Psiphon")) message else "Psiphon: $message")
                }
            } finally {
                if (!active) {
                    PsiphonSocksFront.stop()
                    stopPsiphonWarp()
                    tunFd?.let { cleanupNativeTun(it) }
                }
            }
        }
    }

    private fun startPsiphonWatchdog(session: Int) {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-psiphon-watch", isDaemon = true) {
            while (!stopping && modeOn && !baseStale(session) && hevOn) {
                if (!sleepQuietly(3000)) break
                if (!PsiphonService.isConnected()) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_psiphon_soedinenie_ostanovilos))
                    break
                }
                val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
                if (!hevAlive) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_psiphon_soedinenie_ostanovilos))
                    break
                }
                if (psiphonWarp) {
                    val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull()
                    val phase = status?.optString("phase").orEmpty()
                    val errCode = status?.optString("errorCode").orEmpty().let { if (it == "null") "" else it }
                    val errText = status?.optString("errorMessage").orEmpty().let { if (it == "null") "" else it }
                    if (!PsiphonWarpBridge.isRunning() || status == null || phase == "error" || errCode.isNotBlank()) {
                        val why = listOf(errCode, errText, UiText.get(R.string.ui_warp_kanal_ostanovilsya))
                            .filter { it.isNotBlank() && it != "null" }.joinToString(" · ")
                        if (!stopping && !userStopped) fatal("Psiphon: $why")
                        break
                    }
                }
            }
        }
    }

    private fun startLanternMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        lanternHealthRecovery = false
        lanternVerified = false
        thread(name = "framecraft-lantern", isDaemon = true) {
            val attempt = LanternEngine.armForStart()
            var active = false
            try {
                CoreController.markConnecting("Lantern", BaseModeCatalog.LANTERN, "lantern")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session) || stopping || userStopped) return@thread
                if (!LanternEngine.available(this)) error(UiText.get(R.string.ui_lantern_modul_ne_ustanovlen))
                val s = FrameCraftStore(this).load().settings
                CoreController.updatePipeline(provider = PipelineStepState.OK)
                if (s.lanternViaWarp) {
                    val warpPort = PsiphonWarpBridge.start(this, s, this).getOrElse {
                        error("Lantern WARP: ${it.message?.takeIf { m -> m.isNotBlank() } ?: UiText.get(R.string.ui_kanal_ne_podnyalsya)}")
                    }
                    psiphonWarp = true
                    LanternEngine.warpSocksPort = warpPort
                    CoreController.log(UiText.get(R.string.ui_lantern_kanal_warp_masque_socks_127_0_0_1, warpPort))
                } else {
                    LanternEngine.warpSocksPort = 0
                }
                CoreController.log(UiText.get(R.string.ui_lantern_zapusk_dvizhka))
                if (!LanternEngine.ensureSidecarForConnect(this, attempt)) {
                    if (!LanternEngine.isCurrent(attempt)) return@thread
                    error("Lantern: ${LanternEngine.errorMessage()}")
                }
                if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
                LanternEngine.onHealthVerdict = { reason ->
                    if (!stopping && !userStopped && modeOn && lanternVerified && !lanternHealthRecovery) {
                        lanternHealthRecovery = true
                        thread(name = "framecraft-lantern-health", isDaemon = true) {
                            CoreController.log(UiText.get(R.string.ui_lantern_degradatsiya, reason))
                            if (!stopping && !userStopped && modeOn) {
                                lanternDeaths += 1
                                if (lanternDeaths >= 3) {
                                    CoreController.log(UiText.get(R.string.ui_lantern_degradatsiya_3_raza_podryad_avtovosstano))
                                    lanternDeaths = 0
                                    failPermanently(UiText.get(R.string.ui_lantern_soedinenie_degradirovalo))
                                } else {
                                    fatal(UiText.get(R.string.ui_lantern_soedinenie_degradirovalo))
                                }
                            }
                        }
                    }
                }
                if (!LanternEngine.startTunHandoffService(this, ::establishLanternTun)) {
                    if (!LanternEngine.isCurrent(attempt)) return@thread
                    error("Lantern: ${LanternTunHandoff.errorText().ifBlank { UiText.get(R.string.ui_tun_handoff_ne_zapuschen) }}")
                }
                if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
                CoreController.log(UiText.get(R.string.ui_lantern_podklyuchenie_k_publichnym_serveram))
                if (!LanternEngine.connect(this, attempt)) {
                    if (!LanternEngine.isCurrent(attempt)) return@thread
                    error("Lantern: ${LanternEngine.errorMessage()}")
                }
                if (!LanternEngine.isCurrent(attempt) || baseStale(session) || stopping || userStopped) return@thread
                val pinned = s.lanternServerTag.trim()
                if (pinned.isNotEmpty()) {
                    val selection = runCatching { LanternApi.selectServer(pinned) }.getOrNull()
                    if (!selection.isNullOrBlank()) {
                        CoreController.log(UiText.get(R.string.ui_lantern_vybor_servera, selection))
                    } else {
                        CoreController.log(UiText.get(R.string.ui_lantern_vybor_servera_ne_primenen, pinned))
                    }
                }
                if (!LanternEngine.isCurrent(attempt) || baseStale(session)) return@thread
                lanternDeaths = 0
                active = true
                modeOn = true
                updateNotification(UiText.get(R.string.ui_lantern_podklyuchen))
                CoreController.log(UiText.get(R.string.ui_mode_lantern_podklyuchen_tun_dvizhka))
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                startLanternStats(session)
                startLanternVerification(session)
                startLanternWatchdog(session)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                lanternVerified = false
                if (LanternEngine.cancelConnect(attempt)) {
                    synchronized(nativeLock) {
                        if (LanternEngine.isStoppingAttempt(attempt)) {
                            runCatching { tun?.close() }
                            tun = null
                        }
                        modeOn = false
                    }
                    runCatching { LanternEngine.shutdown() }
                }
                stopPsiphonWarp()
                if (!baseStale(session) && !stopping && !userStopped) {
                    fatal(if (message.startsWith("Lantern")) message else "Lantern: $message")
                }
            } finally {
                LanternEngine.attemptFinished(attempt)
                if (!active) {
                    stopPsiphonWarp()
                    LanternEngine.warpSocksPort = 0
                }
            }
        }
    }

    private fun establishLanternTun(request: LanternTunRequest): ParcelFileDescriptor = synchronized(nativeLock) {
        if (stopping || userStopped) error(UiText.get(R.string.ui_soedinenie_ostanavlivaetsya))
        val routing = FrameCraftStore(this).load().settings.routing
        val builder = Builder()
            .setSession("FrameCraft Lantern")
            .setMtu(request.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { builder.setMetered(false) }
        }
        for ((address, prefix) in request.inet4) builder.addAddress(address, prefix)
        for ((address, prefix) in request.inet6) runCatching { builder.addAddress(address, prefix) }
        if (request.autoRoute) {
            val dns = request.dnsServers.ifEmpty { listOf("172.19.0.2") }
            addTunDnsServers(builder, dns)
            val systemDns = BypassRoutes.parseCidrs(SystemDnsPolicy.bypassAddresses(this))
            val systemDns4 = systemDns.filter { it.family == 4 }
            val systemDns6 = systemDns.filter { it.family == 6 }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (request.routes4.isNotEmpty()) {
                    request.routes4.forEach { (a, p) -> builder.addRoute(a, p) }
                } else if (request.inet4.isNotEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                }
                if (request.routes6.isNotEmpty()) {
                    request.routes6.forEach { (a, p) -> builder.addRoute(a, p) }
                } else if (request.inet6.isNotEmpty()) {
                    builder.addRoute("::", 0)
                }
                request.excludes4.forEach { (a, p) ->
                    runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByName(a), p)) }
                }
                request.excludes6.forEach { (a, p) ->
                    runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByName(a), p)) }
                }
                systemDns.forEach { c ->
                    runCatching { builder.excludeRoute(IpPrefix(InetAddress.getByAddress(c.bytes), c.prefix)) }
                }
            } else {
                if (request.routeRanges4.isNotEmpty()) {
                    val ranges = BypassRoutes.parseCidrs(request.routeRanges4.map { "${it.first}/${it.second}" })
                    BypassRoutes.subtract(ranges, systemDns4).forEach { c ->
                        builder.addRoute(c.toAddressString(), c.prefix)
                    }
                } else if (request.inet4.isNotEmpty()) {
                    if (systemDns4.isEmpty()) {
                        builder.addRoute("0.0.0.0", 0)
                    } else {
                        BypassRoutes.allowedRoutesExcluding(systemDns4, 4).forEach { c ->
                            builder.addRoute(c.toAddressString(), c.prefix)
                        }
                    }
                }
                if (request.routeRanges6.isNotEmpty()) {
                    val ranges = BypassRoutes.parseCidrs(request.routeRanges6.map { "${it.first}/${it.second}" })
                    BypassRoutes.subtract(ranges, systemDns6).forEach { c ->
                        builder.addRoute(c.toAddressString(), c.prefix)
                    }
                } else if (request.inet6.isNotEmpty()) {
                    if (systemDns6.isEmpty()) {
                        builder.addRoute("::", 0)
                    } else {
                        BypassRoutes.allowedRoutesExcluding(systemDns6, 6).forEach { c ->
                            builder.addRoute(c.toAddressString(), c.prefix)
                        }
                    }
                }
            }
        }
        if (routing.domains.isNotEmpty() || routing.cidrs.isNotEmpty()) {
            applyRouting(builder, routing, tunnelIpv6 = request.inet6.isNotEmpty())
        }
        applyLanternPackages(builder, routing)
        applyUnderlying(builder)
        val v4 = request.inet4.firstOrNull() ?: error(UiText.get(R.string.ui_dvizhok_ne_peredal_ipv4_adres))
        runCatching { tun?.close() }
        val pfd = builder.establish() ?: error(UiText.get(R.string.ui_android_ne_smog_sozdat_setevoy_interfeys))
        tun = pfd
        reconnectAttempt = 0
        hevOn = false
        CoreController.setTunReady(
            v4.first,
            dns = request.dnsServers.firstOrNull() ?: "172.19.0.2",
            mtu = request.mtu,
        )
        CoreController.log(UiText.get(R.string.ui_lantern_tun_sozdan_po_planu_dvizhka_mtu, request.mtu))
        pfd
    }

    private fun applyLanternPackages(builder: Builder, routing: dev.framecraft.app.data.SplitTunnel) {
        val allowed = if (routing.mode == "include") {
            routing.packages.filter { it != packageName }.distinct()
        } else {
            emptyList()
        }
        if (allowed.isNotEmpty()) {
            allowed.forEach { pkg ->
                runCatching { builder.addAllowedApplication(pkg) }
                    .onFailure { CoreController.log(UiText.get(R.string.ui_routing_prilozhenie_ne_naydeno, pkg)) }
            }
            return
        }
        runCatching { builder.addDisallowedApplication(packageName) }
        runCatching { builder.addDisallowedApplication("com.android.vending") }
        when (routing.mode) {
            "include" -> disallowAllApps(builder, allowSelf = false)
            "exclude" -> routing.packages.filter { it != packageName }.distinct().forEach { pkg ->
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }
    }

    private fun startLanternStats(session: Int) {
        thread(name = "framecraft-lantern-stats", isDaemon = true) {
            while (!stopping && modeOn && !baseStale(session)) {
                if (!sleepQuietly(if (screenInteractive()) 4000L else 10_000L)) return@thread
                val counters = LanternApi.trafficCountersOrNull() ?: continue
                Telemetry.onTorBytes(counters.first, counters.second)
            }
        }
    }

    private fun startLanternWatchdog(session: Int) {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-lantern-watch", isDaemon = true) {
            while (!stopping && modeOn && !baseStale(session)) {
                if (!sleepQuietly(30_000L)) break
                if (stopping || !modeOn || baseStale(session)) break
                if (psiphonWarp) {
                    val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull()
                    val phase = status?.optString("phase").orEmpty()
                    val errCode = status?.optString("errorCode").orEmpty().let { if (it == "null") "" else it }
                    if (!PsiphonWarpBridge.isRunning() || status == null || phase == "error" || errCode.isNotBlank()) {
                        if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_warp_kanal_ostanovilsya))
                        break
                    }
                }
                if (!screenInteractive()) {
                    if (!LanternEngine.isSessionActive() && !LanternEngine.isRunning) {
                        if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_soedinenie_ostanovilos))
                        break
                    }
                    continue
                }
                if (!LanternEngine.isRunning || !LanternEngine.isSocksReady()) {
                    if (!stopping && !userStopped) fatal(UiText.get(R.string.ui_lantern_soedinenie_ne_otvechaet))
                    break
                }
            }
        }
    }

    private fun startLanternVerification(session: Int) {
        thread(name = "framecraft-lantern-verify", isDaemon = true) {
            val deadline = SystemClock.elapsedRealtime() + LANTERN_VERIFY_TIMEOUT_MS
            var verified = false
            while (!stopping && !userStopped && modeOn && !baseStale(session) && SystemClock.elapsedRealtime() < deadline) {
                if (lanternSocksReachable()) {
                    verified = true
                    break
                }
                if (!sleepQuietly(LANTERN_VERIFY_INTERVAL_MS)) break
            }
            if (stopping || userStopped || !modeOn || baseStale(session)) return@thread
            if (verified) {
                lanternVerified = true
                CoreController.log(UiText.get(R.string.ui_lantern_proverka_trafika_proydena))
                return@thread
            }
            fatal(UiText.get(R.string.ui_lantern_soedinenie_ne_propuskaet_trafik))
        }
    }

    private fun lanternSocksReachable(): Boolean {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", LanternEngine.SOCKS_PORT))
        for (url in LANTERN_PROBE_URLS) {
            val reachable = runCatching {
                val connection = URL(url).openConnection(proxy) as HttpURLConnection
                try {
                    connection.connectTimeout = LANTERN_PROBE_TIMEOUT_MS
                    connection.readTimeout = LANTERN_PROBE_TIMEOUT_MS
                    connection.instanceFollowRedirects = false
                    connection.requestMethod = "GET"
                    connection.useCaches = false
                    connection.responseCode in 200..399
                } finally {
                    connection.disconnect()
                }
            }.getOrDefault(false)
            if (reachable) return true
        }
        return false
    }

    private fun startProtonMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-proton", isDaemon = true) {
            try {
                CoreController.markConnecting("Proton", BaseModeCatalog.PROTON, "proton")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                CoreController.log(UiText.get(R.string.ui_mode_proton_sessiya_i_servery_free))
                val cache = ProtonService.ensureFresh(this)
                    .getOrElse { error("Proton: ${it.message ?: UiText.get(R.string.ui_sessiya_ne_sozdana)}") }
                if (baseStale(session)) return@thread
                val candidates = ProtonService.serverCandidates(cache, s)
                if (candidates.isEmpty()) error(UiText.get(R.string.ui_proton_net_serverov_free))
                val variants = ProtonConfigBuilder.protocols(s.protonProtocol)
                val clientKey = ProtonService.ensureClientKey(this)
                    .getOrElse { error("Proton: ${it.message ?: UiText.get(R.string.ui_sertifikat_ne_poluchen)}") }
                if (baseStale(session)) return@thread
                val probeProtocol = variants.first()
                val probePorts = listOf(ProtonConfigBuilder.effectivePort(s), 443).distinct()
                val probeTargets = candidates.flatMap { candidate -> probePorts.map { candidate to it } }
                var picked: ProtonServer? = null
                var pickedProtocol: ProtonProtocol? = null
                var pickedPort: Int? = null
                CoreController.log(
                    UiText.get(R.string.ui_mode_proton_podbor_ip_serverov_porty, candidates.size, probePorts.joinToString("/"), probeProtocol.label),
                )
                val payloads = probeTargets.map { (candidate, port) ->
                    ProtonConfigBuilder.build(candidate, clientKey, s, probeProtocol, portOverride = port)
                }
                val hit = ProtonProbe.probeMany(this, payloads, timeoutMs = 3000L, concurrency = 12) {
                    stopping || baseStale(session)
                }.getOrNull()
                if (stopping || baseStale(session)) return@thread
                if (hit != null) {
                    val target = probeTargets.getOrNull(hit.index)
                    if (target != null) {
                        picked = target.first
                        pickedProtocol = probeProtocol
                        pickedPort = target.second
                        CoreController.log(
                            UiText.get(R.string.ui_mode_proton_otklik_ms, target.first.cleanName, target.first.exitCountry, hit.rttMs, probeProtocol.label, target.second),
                        )
                    }
                }
                val server = picked ?: error(UiText.get(R.string.ui_proton_net_podhodyaschih_serverov))
                val firstProtocol = pickedProtocol ?: variants.first()
                val selectedPort = pickedPort ?: ProtonConfigBuilder.effectivePort(s)
                ProtonService.markServerOk(server.id)
                CoreController.log(
                    UiText.get(R.string.ui_mode_proton_nagruzka, server.cleanName, server.city, server.exitCountry, server.load),
                )
                val orderedVariants = listOf(firstProtocol) + variants.filter { it != firstProtocol }
                val attempts = buildList {
                    orderedVariants.forEach { add(it to selectedPort) }
                    ProtonConfigBuilder.attemptPorts(s)
                        .filter { it != selectedPort }
                        .forEach { port -> add(firstProtocol to port) }
                }
                val label = "Proton · ${server.cleanName}"
                val address = ProtonConfigBuilder.ADDRESS_V4
                val v6 = ProtonConfigBuilder.addressV6(s)
                val dns = ProtonConfigBuilder.dnsServers(s)
                val mtu = ProtonConfigBuilder.mtu(s)
                val fd = openModeTun(
                    "FrameCraft $label",
                    address,
                    v6.takeIf { it.isNotBlank() },
                    dns,
                    mtu,
                    cfg,
                    allowSelf = true,
                    ipv6 = v6.isNotBlank(),
                )
                if (fd == null) {
                    if (!baseStale(session)) fatal(UiText.get(R.string.ui_tun_ne_podnyalsya, label))
                    return@thread
                }
                tun = fd
                onTunUp()
                if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
                if (baseStale(session)) return@thread
                val sock = CoreController.tunSockPath(this)
                var chosen: ProtonProtocol? = null
                var chosenPort = selectedPort
                var chosenEndpoint = ""
                var lastDetail = ""
                for ((index, attempt) in attempts.withIndex()) {
                    if (stopping || baseStale(session)) return@thread
                    val protocol = attempt.first
                    val port = attempt.second
                    val protocolLabel = "${protocol.label}:$port"
                    val payload = ProtonConfigBuilder.build(server, clientKey, s, protocol, portOverride = port)
                    val endpoint = payload.optString("endpoint")
                    val handshakeSeen = java.util.concurrent.atomic.AtomicBoolean(false)
                    var lastTx = 0L
                    var lastRx = 0L
                    var lastStatAt = 0L
                    var lastLogAt = 0L
                    var phaseText = UiText.get(R.string.ui_faza_0)
                    var endpointSeen = endpoint
                    val started = WarpEngine.startDirect(this, payload.toString(), sock) { line ->
                        when {
                            line.startsWith("STATS|") -> {
                                val fields = line.removePrefix("STATS|").split(' ').mapNotNull { part ->
                                    val i = part.indexOf('=')
                                    if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
                                }.toMap()
                                val tx = fields["tx"]?.toLongOrNull() ?: 0L
                                val rx = fields["rx"]?.toLongOrNull() ?: 0L
                                val hs = fields["hs"]?.toLongOrNull() ?: 0L
                                if (hs > 0) {
                                    handshakeSeen.set(true)
                                    ProbeRunner.onEngineStats(true)
                                }
                                val now = System.currentTimeMillis()
                                val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
                                val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                                val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                                lastTx = tx
                                lastRx = rx
                                lastStatAt = now
                                Telemetry.onTorBytes(tx, rx)
                                if (handshakeSeen.get() && dt > 0) {
                                    ProbeRunner.onEngineStats(true, downMbps = down, upMbps = up)
                                }
                                if (now - lastLogAt >= 10_000L) {
                                    lastLogAt = now
                                    CoreController.log(
                                        UiText.get(R.string.ui_mode_obrabotka_tx_rx, label, tx, rx, protocolLabel, phaseText, endpointSeen),
                                    )
                                }
                            }
                            line.startsWith("HANDSHAKE|") -> {
                                handshakeSeen.set(true)
                                ProbeRunner.onEngineStats(true)
                            }
                            line.startsWith("PHASE|") -> {
                                val parts = line.split('|')
                                phaseText = UiText.get(R.string.ui_faza, parts.getOrNull(1).orEmpty())
                                endpointSeen = parts.getOrNull(2).orEmpty().ifBlank { endpointSeen }
                            }
                            line.startsWith("OK|") -> CoreController.log("[mode] $label: ${line.removePrefix("OK|")}")
                            line.startsWith("LOG|") -> CoreController.log("[mode] $label: ${line.removePrefix("LOG|")}")
                            else -> CoreController.log("[mode] $label: $line")
                        }
                    }
                    if (started.isFailure) {
                        lastDetail = started.exceptionOrNull()?.message.orEmpty()
                        CoreController.log(UiText.get(R.string.ui_mode_ne_zapustilsya, label, protocolLabel, lastDetail))
                        continue
                    }
                    if (!CoreController.serveTunFd(sock, fd) { !WarpEngine.isRunning() }) {
                        lastDetail = WarpEngine.lastDirectOutput()
                        WarpEngine.stop()
                        CoreController.log(UiText.get(R.string.ui_mode_tun_fd_ne_doshel, label, protocolLabel))
                        break
                    }
                    CoreController.log(UiText.get(R.string.ui_mode_ozhidanie_rukopozhatiya_c31fb9, label, protocolLabel, endpoint))
                    val waitMs = if (index == 0) 8000L else 4000L
                    val deadline = System.currentTimeMillis() + waitMs
                    while (!handshakeSeen.get() && System.currentTimeMillis() < deadline &&
                        !stopping && !baseStale(session) && WarpEngine.isRunning()
                    ) {
                        sleepQuietly(200L)
                    }
                    if (handshakeSeen.get()) {
                        chosen = protocol
                        chosenPort = port
                        chosenEndpoint = endpointSeen
                        break
                    }
                    lastDetail = WarpEngine.lastDirectOutput()
                    WarpEngine.stop()
                    if (stopping || baseStale(session)) return@thread
                    val next = attempts.getOrNull(index + 1)?.let { "${it.first.label}:${it.second}" } ?: UiText.get(R.string.ui_varianty_zakonchilis)
                    CoreController.log(UiText.get(R.string.ui_mode_bez_rukopozhatiya, label, protocolLabel, next))
                }
                if (stopping || baseStale(session)) {
                    WarpEngine.stop()
                    return@thread
                }
                val connected = chosen
                if (connected == null) {
                    ProtonService.markServerFailed(server.id)
                    fatal(UiText.get(R.string.ui_net_rukopozhatiya, label) + if (lastDetail.isNotBlank()) " · $lastDetail" else "")
                    return@thread
                }
                modeOn = true
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                CoreController.setTunReady(address, dns.first(), mtu)
                updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, label))
                CoreController.log(UiText.get(R.string.ui_mode_podklyuchen_46d324, label, connected.label, chosenPort, chosenEndpoint, address))
                AutoProbe.run(cfg.settings)
                watchdog = thread(name = "framecraft-proton-watch", isDaemon = true) {
                    while (!stopping && modeOn && !baseStale(session) && WarpEngine.isRunning()) {
                        if (!sleepQuietly(1500)) break
                    }
                    if (!stopping && !baseStale(session) && !userStopped && modeOn && !WarpEngine.isRunning()) {
                        fatal(UiText.get(R.string.ui_ostanovilsya, label))
                    }
                }
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log(UiText.get(R.string.ui_mode_proton_oshibka, message))
                if (!baseStale(session)) fatal("Proton: $message")
            }
        }
    }

    private fun startMasqueMode(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-masque", isDaemon = true) {
            try {
                CoreController.markConnecting("MASQUE", "masque", "masque")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                Telemetry.reset()
                if (baseStale(session)) return@thread
                val s = FrameCraftStore(this).load().settings
                if (!MasqueNativeEngine.ensureLoaded()) {
                    if (!baseStale(session)) failMasqueOrHybrid(UiText.get(R.string.ui_masque_biblioteka_ne_zagruzhena))
                    return@thread
                }
                CoreController.log(UiText.get(R.string.ui_mode_masque_podgotovka_profilya))
                val identity = WarpEngine.startMasque(this, android.os.Build.MODEL ?: "Android")
                    .getOrElse { error(it.message ?: UiText.get(R.string.ui_registratsiya_ne_udalas)) }
                if (baseStale(session)) return@thread
                val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(identity) }.getOrNull().orEmpty()
                val (v4Raw, v6Raw) = WarpEngine.extractIdentityAddress(inspected.ifBlank { identity })
                val v4 = v4Raw.ifBlank { "172.16.0.2" }
                val v4Only = s.warpIpv4Only || v6Raw.isNullOrBlank()
                val v6 = if (v4Only) null else v6Raw
                val virtualDns = dev.framecraft.app.connect.MasqueSmartDns.usesVirtualDns(s)
                val dns = if (virtualDns) {
                    if (v4Only) listOf("192.0.2.3") else listOf("192.0.2.3", "2001:db8:1111::3")
                } else {
                    buildList {
                        add("1.1.1.1")
                        add("1.0.0.1")
                        if (!v4Only) {
                            add("2606:4700:4700::1111")
                            add("2606:4700:4700::1001")
                        }
                    }
                }
                val fd = openModeTun("FrameCraft MASQUE", v4, v6, dns, 1280, cfg, virtualDns, nonBlocking = true, allowSelf = true, ipv6 = !v4Only)
                if (fd == null) {
                    if (!baseStale(session)) failMasqueOrHybrid(UiText.get(R.string.ui_masque_tun_ne_podnyalsya))
                    return@thread
                }
                tun = fd
                onTunUp()
                if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) return@thread
                if (baseStale(session)) return@thread
                val masqueStarted = WarpEngine.startMasqueSession(this, fd.fd, this)
                if (masqueStarted.isFailure) {
                    if (!baseStale(session)) failMasqueOrHybrid("MASQUE: ${masqueStarted.exceptionOrNull()?.message ?: UiText.get(R.string.ui_ne_zapustilsya)}")
                    return@thread
                }
                if (stopping || baseStale(session)) {
                    WarpEngine.stopMasque()
                    return@thread
                }
                masqueSession = true
                modeOn = true
                CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
                CoreController.setTunReady(v4, dns.first(), 1280)
                updateNotification(UiText.get(R.string.ui_masque_podklyuchen))
                CoreController.log(UiText.get(R.string.ui_mode_masque_transport, v4, s.masqueTransport))
                startMasqueStats(session)
                AutoProbe.runDirectDelayed(s)
                watchdog = thread(name = "framecraft-masque-watch", isDaemon = true) {
                    while (!stopping && modeOn && !baseStale(session)) {
                        if (!sleepQuietly(3000)) break
                        if (stopping || baseStale(session) || !modeOn) break
                        val status = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull() ?: continue
                        val phase = status.optString("phase")
                        val errCode = status.optString("errorCode").let { if (it == "null") "" else it }
                        val errText = status.optString("errorMessage").let { if (it == "null") "" else it }
                        if (phase == "error" || errCode.isNotBlank()) {
                            val why = listOf(errCode, errText, UiText.get(R.string.ui_oshibka_de6012))
                                .filter { it.isNotBlank() }.joinToString(" · ")
                            failMasqueOrHybrid("MASQUE: $why")
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log(UiText.get(R.string.ui_mode_masque_oshibka, message))
                if (!baseStale(session)) failMasqueOrHybrid("MASQUE: $message")
            }
        }
    }

    private fun startMasqueStats(session: Int) {
        thread(name = "framecraft-masque-stats", isDaemon = true) {
            var lastTx = 0L
            var lastRx = 0L
            var lastStatAt = 0L
            var lastLogAt = 0L
            var lastProbeAt = 0L
            while (!stopping && modeOn && masqueSession && !baseStale(session)) {
                val interactive = screenInteractive()
                if (!sleepQuietly(if (interactive) 1000L else 5_000L)) return@thread
                val obj = runCatching { org.json.JSONObject(WarpEngine.masqueStatusJson()) }.getOrNull() ?: continue
                val phase = obj.optString("phase").let { if (it == "null") "" else it }
                val tx = obj.optLong("txBytes")
                val rx = obj.optLong("rxBytes")
                val transport = obj.optString("transport").let { if (it == "null") "" else it }
                val dns = obj.optString("activeDnsProvider").let { if (it == "null") "" else it }
                val dnsMs = obj.optLong("dnsLatencyMs")
                val reconnects = obj.optLong("reconnectCount")
                val smartDns = obj.optLong("smartDnsQueries")
                val now = System.currentTimeMillis()
                val dt = if (lastStatAt > 0) (now - lastStatAt).coerceAtLeast(1) else 0L
                val down = if (dt > 0) (rx - lastRx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                val up = if (dt > 0) (tx - lastTx).coerceAtLeast(0) * 8.0 / dt / 1000.0 else 0.0
                lastTx = tx
                lastRx = rx
                lastStatAt = now
                val healthy = phase == "connected"
                Telemetry.onTorBytes(tx, rx)
                if (interactive && now - lastProbeAt >= 5000L) {
                    lastProbeAt = now
                    val detail = obj.optString("errorMessage").let { if (it == "null") "" else it }.ifBlank { obj.optString("errorCode").let { if (it == "null") "" else it } }
                    if (healthy) {
                        ProbeRunner.onEngineStats(true, pingMs = dnsMs.takeIf { it > 0 }, downMbps = down, upMbps = up)
                    } else if (detail.isNotBlank()) {
                        ProbeRunner.onEngineStats(false, detail = detail)
                    }
                }
                if (interactive && now - lastLogAt >= 10_000L) {
                    lastLogAt = now
                    CoreController.log(
                        UiText.get(R.string.ui_mode_masque_obrabotka_tx_rx_faza_transport_dns_m, tx, rx, phase, transport, dns, dnsMs, reconnects, smartDns),
                    )
                }
            }
        }
    }

    override fun protectAndBindSocket(fd: Int, expectedGeneration: Long, requireVpnProtection: Boolean): Int {
        if (fd < 0) return MasqueServiceCallback.BIND_REJECTED
        if (expectedGeneration > 0L && expectedGeneration != getUnderlyingNetworkGeneration()) {
            return MasqueServiceCallback.BIND_STALE
        }
        val protected = runCatching { protect(fd) }.getOrDefault(false)
        if (requireVpnProtection && !protected) return MasqueServiceCallback.BIND_REJECTED
        val net = defaultNetwork
        if (net != null) {
            val bound = runCatching {
                ParcelFileDescriptor.fromFd(fd).use { dup -> net.bindSocket(dup.fileDescriptor) }
                true
            }.getOrDefault(false)
            if (!bound) return MasqueServiceCallback.BIND_STALE
        }
        return MasqueServiceCallback.BIND_BOUND
    }

    override fun getUnderlyingFamilyMask(): Int =
        MasqueServiceCallback.FAMILY_MASK_IPV4 or MasqueServiceCallback.FAMILY_MASK_IPV6

    override fun getUnderlyingNetworkGeneration(): Long = underlyingGen

    override fun resolveUnderlyingHost(host: String): Array<String> {
        val clean = host.trim()
        if (clean.isEmpty()) return emptyArray()
        val net = defaultNetwork
        return runCatching {
            val list = if (net != null) net.getAllByName(clean) else InetAddress.getAllByName(clean)
            list.mapNotNull { it.hostAddress }.distinct().toTypedArray()
        }.getOrDefault(emptyArray())
    }

    override fun onIdentityRefreshed(portableJsonBytes: ByteArray): Boolean {
        if (portableJsonBytes.isEmpty()) return false
        return runCatching {
            ModeSecrets.saveMasqueIdentity(this, String(portableJsonBytes, Charsets.UTF_8))
            true
        }.getOrDefault(false)
    }

    private fun startBase(cfg: dev.framecraft.app.data.AppConfig) {
        val session = synchronized(this) {
            baseSession += 1
            baseWatchSession = baseSession
            baseSession
        }
        thread(name = "framecraft-base", isDaemon = true) {
            try {
                CoreController.markConnecting("Base", "base", "desync")
                CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
                Telemetry.reset()
                if (baseStale(session)) return@thread
                BaseEngine.stop()
                if (!BaseEngine.available(this)) {
                    failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_zagruzhen))
                    return@thread
                }
                val s = cfg.settings
                val wifi = BaseSmartPicker.isWifi(this)
                val netLabel = BaseSmartPicker.networkLabel(wifi)
                val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
                val auto = s.baseAuto
                val storedId = BaseSmartPicker.storedId(s, wifi)
                val preferred = resolveBaseStrategy(storedId)?.let { st ->
                    if (st.id == BaseMlAnalyzer.DYNAMIC_ID) {
                        runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
                            ?: resolveBaseStrategy(storedId)
                    } else {
                        st
                    }
                }
                val strategy = (if (auto) autoBaseStrategy(s, wifi) else null)
                    ?: preferred
                    ?: BaseStrategies.candidates(this).firstOrNull { it.enabled && it.args.isNotEmpty() }
                if (strategy == null) {
                    failBaseOrHybrid(UiText.get(R.string.ui_net_podhodyaschih_strategiy))
                    return@thread
                }
                if (baseStale(session)) return@thread
                if (auto) {
                    CoreController.log(UiText.get(R.string.ui_base_avto_rezhim, strategy.label, netLabel))
                    FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, strategy.id) }
                } else {
                    CoreController.log(UiText.get(R.string.ui_base_zapusk_vruchnuyu, strategy.label, netLabel))
                }
                if (baseStale(session)) {
                    BaseEngine.stop()
                    return@thread
                }
                baseActiveId = strategy.id
                if (!auto && strategy.id != "cmd") {
                    FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, strategy.id) }
                }
                CoreController.updatePipeline(
                    provider = PipelineStepState.OK,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                if (s.tgProxyEnabled) {
                    TgProxyService.start(this)
                    CoreController.log(UiText.get(R.string.ui_base_telegram_servis_servis_zapuschen))
                }
                CoreController.updatePipeline(
                    carrier = PipelineStepState.OK,
                    auth = PipelineStepState.OK,
                )
                val hybridSplit = activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpSplit
                val warpArgs = hybridWarpExtraArgs(cfg, session, allowEnroll = false)
                if (hybridSplit && ModeSecrets.loadWarpIdentity(this)?.isValid() != true &&
                    ModeSecrets.loadAwgConfig(this) == null
                ) {
                    scheduleHybridEnroll(session)
                }
                if (baseStale(session)) {
                    BaseEngine.stop()
                    return@thread
                }
                openBaseTun(cfg, strategy, host, warpArgs)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log(UiText.get(R.string.ui_base_oshibka_zapuska, message))
                if (!baseStale(session) && !userStopped) {
                    BaseEngine.stop()
                    failBaseOrHybrid("Base: $message")
                }
            }
        }
    }

    private fun baseStale(session: Int): Boolean = session != baseSession || stopping

    private fun autoBaseStrategy(s: AppSettings, wifi: Boolean): BaseStrategy? {
        BaseStrategies.byId(this, AutopilotController.SYNTH_ID)
            ?.takeIf { it.enabled && it.args.isNotEmpty() && AutopilotAnalyzer.hasYoutubeFilter(it.command) }
            ?.let { return it }
        val isMobile = !wifi
        val cached = runCatching {
            val netKey = AutopilotAnalyzer.networkKey(this, isMobile)
            val isp = AutopilotAnalyzer.ispTag(this, isMobile)
            AutopilotController.cached(this, netKey, isp)
        }.getOrNull()
        if (cached != null && cached.args.isNotBlank() && AutopilotAnalyzer.hasYoutubeFilter(cached.args)) {
            return BaseStrategy(
                id = cached.strategyId.ifBlank { AutopilotController.SYNTH_ID },
                name = cached.label.ifBlank { UiText.get(R.string.ui_avto) },
                description = UiText.get(R.string.ui_kesh_avto, AutopilotAnalyzer.profileLabel(cached.tspuProfile)),
                tags = listOf("auto", "cache"),
                protocol = "any",
                sni = "www.youtube.com",
                weight = 300,
                args = BaseStrategies.splitArgs(cached.args),
            )
        }
        val stored = resolveBaseStrategy(BaseSmartPicker.storedId(s, wifi))
        if (stored != null) return stored
        val dynamic = runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
            ?.takeIf { it.enabled && it.args.isNotEmpty() }
        return dynamic ?: resolveBaseStrategy("preset-youtube")
    }

    private fun resolveBaseStrategy(id: String): BaseStrategy? {
        if (id.startsWith("cmd:")) {
            val cmd = id.removePrefix("cmd:").trim()
            return cmd.takeIf { it.isNotBlank() }?.let { BaseStrategies.custom(it) }
        }
        if (id.isBlank()) return null
        return BaseStrategies.byId(this, id) ?: BaseCatalog.byId(this, id)
    }

    private fun scheduleHybridEnroll(session: Int) {
        if (hybridEnrollStarted) return
        hybridEnrollStarted = true
        thread(name = "framecraft-hybrid-enroll", isDaemon = true) {
            CoreController.log(UiText.get(R.string.ui_mode_gibrid_poluchenie_klyucha_warp_v_fone))
            val enrolled = WarpEngine.enroll(this, Build.MODEL ?: "Android", 30000L).getOrNull()
            if (enrolled == null) {
                hybridEnrollStarted = false
                CoreController.log(UiText.get(R.string.ui_mode_gibrid_warp_ne_otvechaet_bazovyy_rezhim_bez))
                return@thread
            }
            ModeSecrets.saveWarpIdentity(this, enrolled)
            if (stopping || userStopped || baseStale(session)) return@thread
            val s = FrameCraftStore(this).load().settings
            if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpSplit) {
                val written = dev.framecraft.app.connect.HybridWarpConfig.write(this, s, enrolled)
                if (written) {
                    CoreController.log(UiText.get(R.string.ui_mode_gibrid_klyuch_warp_poluchen_soedinenie_podk))
                }
            }
        }
    }

    private fun hybridWarpExtraArgs(
        cfg: dev.framecraft.app.data.AppConfig,
        session: Int,
        allowEnroll: Boolean = true,
    ): List<String> {
        val s = cfg.settings
        if (activeMode(s) != BaseModeCatalog.HYBRID || !s.hybridWarpSplit) return emptyList()
        if (baseStale(session)) return emptyList()
        val file = dev.framecraft.app.connect.HybridWarpConfig.file(this)
        val custom = ModeSecrets.loadAwgConfig(this)
        val saved = ModeSecrets.loadWarpIdentity(this)?.takeIf { it.isValid() }
        val identity = if (saved != null) {
            saved
        } else if (custom != null) {
            WarpIdentity(addressV4 = custom.addressV4, addressV6 = custom.addressV6)
        } else {
            if (!allowEnroll) {
                runCatching { file.delete() }
                return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
            }
            CoreController.log(UiText.get(R.string.ui_mode_gibrid_poluchenie_klyucha_warp))
            val enrolled = WarpEngine.enroll(this, Build.MODEL ?: "Android", 8000L)
                .getOrElse { err ->
                    CoreController.log(UiText.get(R.string.ui_mode_gibrid_warp_ne_otvechaet, err.message ?: UiText.get(R.string.ui_oshibka_de6012)))
                    return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
                }
            ModeSecrets.saveWarpIdentity(this, enrolled)
            enrolled
        }
        if (baseStale(session)) return emptyList()
        if (!dev.framecraft.app.connect.HybridWarpConfig.write(this, s, identity)) {
            CoreController.log(UiText.get(R.string.ui_mode_gibrid_ne_udalos_sohranit_konfig_warp))
        }
        return dev.framecraft.app.connect.HybridWarpConfig.args(s, file)
    }

    private fun directRoutingArgs(routing: dev.framecraft.app.data.SplitTunnel): List<String> {
        if (routing.domains.isEmpty()) return emptyList()
        val (rules, ruDomestic) = RoutingPresets.engineDomainRules(routing.domains)
        if (rules.isEmpty() && !ruDomestic) return emptyList()
        val args = mutableListOf<String>()
        if (rules.isNotEmpty()) args += listOf("--direct-domains", rules.joinToString(","))
        if (ruDomestic) args += "--direct-ru-domains"
        return args
    }

    private fun engineFeatureArgs(settings: dev.framecraft.app.data.AppSettings): List<String> {
        val args = mutableListOf<String>()
        if (settings.engineRaceGroups) args += "--race-groups"
        if (settings.engineHrr) args += "--hrr"
        if (settings.engineDnsNoFallback) args += "--dns-no-fallback"
        if (settings.blockIPv6) args += "--no-ipv6"
        if (settings.warpDnsPreset != "auto") {
            val servers = dev.framecraft.app.connect.DnsCatalog.optionalServersFor(settings.warpDnsPreset)
            if (servers.isNotEmpty()) args += listOf("--dns-servers", servers.joinToString(","))
            val doh = dev.framecraft.app.connect.DnsCatalog.dohFor(settings.warpDnsPreset)
            val dohIp = dev.framecraft.app.connect.DnsCatalog.dohIpFor(settings.warpDnsPreset)
            if (doh.isNotBlank() && dohIp.isNotBlank()) {
                args += listOf("--doh-url", doh, "--doh-ip", dohIp)
            }
        }
        if (settings.engineAiDnsIp.isNotBlank()) args += listOf("--ai-dns-ip", settings.engineAiDnsIp)
        if (settings.engineGameDnsIp.isNotBlank()) args += listOf("--game-dns-ip", settings.engineGameDnsIp)
        if (settings.engineYoutubeProxyIp.isNotBlank()) args += listOf("--youtube-proxy-ip", settings.engineYoutubeProxyIp)
        settings.engineDomainRules.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            args += listOf("--domain-rule", it)
        }
        return args
    }

    private fun openBaseTun(
        cfg: dev.framecraft.app.data.AppConfig,
        strategy: BaseStrategy,
        host: String,
        warpArgs: List<String> = emptyList(),
    ) {
        if (tun != null || stopping) return
        val builder = Builder()
            .setSession("FrameCraft Base")
            .setMtu(BASE_MTU)
            .addAddress("198.18.0.1", 32)
        addTunDnsServers(builder, listOf("198.18.0.2"))
        val useIpv6 = runCatching {
            builder.addAddress("fc00::1", 128)
            true
        }.getOrDefault(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
        applyRouting(builder, routing, tunnelIpv6 = useIpv6)
        applyRoutingPackages(builder, routing)
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            failBaseOrHybrid("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            failBaseOrHybrid(UiText.get(R.string.ui_tun_establish_vernul_null))
            return
        }
        tun = fd
        onTunUp()
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
        if (stopping) return
        if (baseStale(baseWatchSession)) return
        val engineArgs = engineFeatureArgs(cfg.settings) + warpArgs + directRoutingArgs(routing)
        if (routing.domains.isNotEmpty()) {
            CoreController.log(UiText.get(R.string.ui_routing_base_domeny_napryamuyu, routing.domains.size))
        }
        val rc = runCatching {
            BaseEngine.startWithTun(this, strategy, strategy.sni.ifBlank { host }, fd, BASE_MTU, engineArgs)
        }.getOrElse {
            failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_zapustilsya, it.message ?: it.javaClass.simpleName))
            return
        }
        if (rc != 0) {
            failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_vernul_kod, rc))
            return
        }
        if (!BaseEngine.isRunning() || !BaseEngine.waitSocks(2500)) {
            BaseEngine.stop()
            if (!stopping) failBaseOrHybrid(UiText.get(R.string.ui_dvizhok_base_ne_otvetil))
            return
        }
        baseOn = true
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = BASE_MTU)
        updateNotification(UiText.get(R.string.ui_base_podklyuchen))
        CoreController.log(UiText.get(R.string.ui_base_tun_gotov, strategy.label))
        startBaseStats()
        startBaseWatchdog()
        AutoProbe.run(cfg.settings, dev.framecraft.app.base.BaseEngine.PORT)
    }

    private fun startBaseStats() {
        thread(name = "framecraft-base-stats", isDaemon = true) {
            var lastLogAt = 0L
            while (!stopping && baseOn) {
                val interactive = screenInteractive()
                if (!sleepQuietly(if (interactive) 1000L else 5_000L)) return@thread
                val json = BaseEngine.statsJson()
                if (json.isBlank()) continue
                Telemetry.onBaseStats(json)
                runCatching { AutopilotController.observeEngineStats(this@FrameCraftVpnService, json) }
                val now = System.currentTimeMillis()
                if (interactive && now - lastLogAt >= 10_000L) {
                    lastLogAt = now
                    val o = runCatching { org.json.JSONObject(json) }.getOrNull()
                    if (o != null) {
                        CoreController.log(
                            UiText.get(R.string.ui_base_obrabotka_tx_rx_tcp_udp_doh_smart_dns_ai_de, o.optLong("txBytes"), o.optLong("rxBytes"), o.optLong("activeTcp"), o.optLong("totalTcp"), o.optLong("totalUdp"), o.optLong("dohQueries"), o.optLong("dnsFallback"), o.optLong("smartSynths"), o.optLong("aiProxyDead"), o.optLong("observedGgc"), o.optLong("quicDropped"), o.optLong("cascadeFails")),
                        )
                    }
                }
            }
        }
    }

    private fun startBaseWatchdog() {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-base-watch", isDaemon = true) {
            var lastProbe = 0L
            var socksFails = 0
            val session = baseWatchSession
            while (!stopping && baseOn && !baseStale(session)) {
                if (!sleepQuietly(if (screenInteractive()) 4000 else 15_000)) return@thread
                if (stopping || !baseOn || baseStale(session)) break
                val s = FrameCraftStore(this).load().settings
                val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
                val socksOk = BaseEngine.isRunning() && BaseEngine.waitSocks(900)
                if (!socksOk) {
                    socksFails++
                    if (socksFails >= 2) {
                        CoreController.log(UiText.get(R.string.ui_base_socks_ne_otvechaet_6e4ed3))
                        if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpFallback) {
                            if (hybridFallback(UiText.get(R.string.ui_socks_ne_otvechaet))) break
                        }
                        if (s.baseAuto && rotateBaseStrategy(UiText.get(R.string.ui_socks_ne_otvechaet))) {
                            socksFails = 0
                            lastProbe = System.currentTimeMillis()
                            continue
                        }
                        if (!hybridFallback(UiText.get(R.string.ui_socks_ne_otvechaet))) reconnectBase(UiText.get(R.string.ui_base_socks_ne_otvechaet))
                        break
                    }
                    continue
                }
                socksFails = 0
                if (networkDown) {
                    lastProbe = System.currentTimeMillis()
                    continue
                }
                val now = System.currentTimeMillis()
                if (now - lastProbe < if (screenInteractive()) 12_000 else 30_000) continue
                lastProbe = now
                val probeStarted = System.currentTimeMillis()
                val download = BaseProbe.download(host, timeoutMs = 3500)
                val probeMs = System.currentTimeMillis() - probeStarted
                if (download.ok) {
                    ProbeRunner.onEngineStats(true, pingMs = probeMs)
                    continue
                }
                val why = BaseDiagnostics.errorLabel(download.errorKind)
                ProbeRunner.onEngineStats(false, detail = why)
                CoreController.log(UiText.get(R.string.ui_base_proverka_ne_proshla_b, why, download.bytes))
                if (activeMode(s) == BaseModeCatalog.HYBRID && s.hybridWarpFallback) {
                    if (hybridFallback(UiText.get(R.string.ui_proverka_ne_proshla, why))) break
                }
                if (s.baseAuto) {
                    if (System.currentTimeMillis() - baseRotateFailedAt < 60_000L) {
                        continue
                    }
                    if (rotateBaseStrategy("$host: $why")) {
                        baseRotateFailedAt = 0L
                        lastProbe = System.currentTimeMillis()
                        continue
                    }
                    baseRotateFailedAt = System.currentTimeMillis()
                    if (!hybridFallback(UiText.get(R.string.ui_rotatsiya_ne_udalas, why))) reconnectBase(UiText.get(R.string.ui_avto_rotatsiya_ne_udalas, why))
                } else {
                    if (!hybridFallback(UiText.get(R.string.ui_proverka_ne_proshla, why))) reconnectBase(UiText.get(R.string.ui_proverka_ne_proshla, why))
                }
                break
            }
        }
    }

    private fun rotateBaseStrategy(reason: String): Boolean {
        if (stopping || baseRotating) return false
        val session = baseWatchSession
        if (baseStale(session)) return false
        baseRotating = true
        try {
            val s = FrameCraftStore(this).load().settings
            val wifi = BaseSmartPicker.isWifi(this)
            val netLabel = BaseSmartPicker.networkLabel(wifi)
            val host = s.baseProbeHost.ifBlank { "www.youtube.com" }
            val stored = BaseSmartPicker.storedId(s, wifi)
            val currentId = baseActiveId.ifBlank { resolveBaseStrategy(stored)?.id.orEmpty() }
            val dynamic = runCatching { BaseMlAnalyzer.refresh(this, probeReachability = false) }.getOrNull()
            val own = (listOfNotNull(dynamic) + BaseStrategies.candidates(this))
                .filter { it.id != currentId && it.enabled && it.args.isNotEmpty() }
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<BaseStrategy> { AutopilotAnalyzer.hasYoutubeFilter(it.command) }
                        .thenByDescending { it.weight },
                )
                .take(8)
            val reserves = BaseCatalog.reserveCandidates(this)
                .filter { it.id != currentId && it.id !in own.map { ownStrategy -> ownStrategy.id } }
            val alternatives = own + reserves
            CoreController.log(UiText.get(R.string.ui_base_avto_pereklyuchenie, reason))
            BaseEngine.stop()
            val tunFd = tun
            val loadedCfg = FrameCraftStore(this).load()
            val warpArgs = hybridWarpExtraArgs(loadedCfg, session, allowEnroll = false)
            val featureArgs = engineFeatureArgs(loadedCfg.settings)
            for (alt in alternatives) {
                if (baseStale(session)) return false
                val started = if (baseOn && tunFd != null) {
                    runCatching {
                        BaseEngine.startWithTun(this, alt, alt.sni.ifBlank { host }, tunFd, BASE_MTU, featureArgs + warpArgs)
                    }.getOrDefault(-1) == 0
                } else {
                    BaseEngine.start(this, alt, alt.sni.ifBlank { host }) == 0
                }
                if (!started) continue
                if (!BaseEngine.waitSocks(2500) || baseStale(session)) {
                    BaseEngine.stop()
                    if (baseStale(session)) return false
                    continue
                }
                val download = BaseProbe.download(host, timeoutMs = 3500)
                if (download.ok && !baseStale(session)) {
                    baseActiveId = alt.id
                    baseRotateFailedAt = 0L
                    FrameCraftStore(this).updateSettings { st -> BaseSmartPicker.withStrategy(st, wifi, alt.id) }
                    CoreController.log(UiText.get(R.string.ui_base_avto_vybrana_b, alt.label, download.bytes, netLabel))
                    QuickTileService.requestSync(this)
                    return true
                }
                CoreController.log(UiText.get(R.string.ui_base_avto_propusk, alt.label, BaseDiagnostics.errorLabel(download.errorKind)))
                BaseEngine.stop()
            }
            val prev = if (currentId.isNotBlank()) resolveBaseStrategy(currentId) else null
            if (prev != null && !baseStale(session)) {
                val started = if (baseOn && tunFd != null) {
                    runCatching {
                        BaseEngine.startWithTun(this, prev, prev.sni.ifBlank { host }, tunFd, BASE_MTU, featureArgs + warpArgs)
                    }.getOrDefault(-1) == 0
                } else {
                    BaseEngine.start(this, prev, prev.sni.ifBlank { host }) == 0
                }
                if (started && BaseEngine.waitSocks(2500) && !baseStale(session)) {
                    CoreController.log(UiText.get(R.string.ui_base_avto_ostavlena, prev.label))
                    baseRotateFailedAt = System.currentTimeMillis()
                    QuickTileService.requestSync(this)
                    return true
                }
                BaseEngine.stop()
            }
            BaseEngine.stop()
            baseRotateFailedAt = System.currentTimeMillis()
            return false
        } finally {
            baseRotating = false
        }
    }

    private fun reconnectBase(reason: String) {
        if (stopping || userStopped || reconnecting) return
        reconnecting = true
        CoreController.log(UiText.get(R.string.ui_base_perepodklyuchenie, reason))
        stopTunnel(preserveError = false)
        scheduleReconnect(reason, fast = true)
        reconnecting = false
    }

    private fun startTor(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {        torProfile = p
        thread(name = "framecraft-tor", isDaemon = true) {
            CoreController.markConnecting("Tor", "tor", "tor")
            CoreController.beginPipeline(
                cfg.settings.connectionPipelineEnabled,
                provider = PipelineStepState.RUNNING,
                carrier = PipelineStepState.RUNNING,
                auth = PipelineStepState.RUNNING,
            )
            Telemetry.reset()
            if (stopping) return@thread
            val res = dev.framecraft.app.tor.TorRouter.connect(this, cfg, p) {
                if (stopping) throw dev.framecraft.app.tor.TorRouter.Cancelled()
                openTorTun(p, cfg)
            }
            res.onFailure { e ->
                if (e !is dev.framecraft.app.tor.TorRouter.Cancelled && !stopping) {
                    fatal("Tor: ${e.message}")
                }
            }
        }
    }

    private fun openTorTun(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
        if (tun != null || stopping) return
        val builder = Builder()
            .setSession("FrameCraft Tor")
            .setMtu(TOR_MTU)
            .addAddress("198.18.0.1", 32)
        addTunDnsServers(builder, listOf("198.18.0.2"))
        val useIpv6 = runCatching {
            builder.addAddress("fc00::1", 128)
            true
        }.getOrDefault(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
        applyRouting(builder, routing, tunnelIpv6 = useIpv6)
        applyRoutingPackages(builder, routing)
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
            return
        }
        tun = fd
        onTunUp()
        hevOn = false
        if (!dev.framecraft.app.tor.HevTunnel.available) {
            fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}")
            return
        }
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
        if (stopping) return
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(dev.framecraft.app.tor.TorEngine.socksPort, TOR_MTU),
                fd.fd,
            )
        }.getOrElse {
            fatal(UiText.get(R.string.ui_hev_ne_zapustilsya, it.message))
            return
        }
        if (rc != 0) {
            fatal(UiText.get(R.string.ui_hev_vernul_kod, rc))
            return
        }
        hevOn = true
        CoreController.updatePipeline(
            provider = PipelineStepState.OK,
            carrier = PipelineStepState.OK,
            auth = PipelineStepState.OK,
        )
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = TOR_MTU)
        updateNotification(UiText.get(R.string.ui_tor_podklyuchen))
        CoreController.log(UiText.get(R.string.ui_tor_tun_gotov_socks5_127_0_0_1, dev.framecraft.app.tor.TorEngine.socksPort))
        startTorWatchdog()
        startTorStats()
        AutoProbe.run(cfg.settings, dev.framecraft.app.tor.TorEngine.socksPort)
    }

    private fun startTots(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
        thread(name = "framecraft-tots", isDaemon = true) {
            CoreController.markConnecting(p.name.ifBlank { "ToTS" }, "tots", "tots")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (stopping) return@thread
            val baseDir = java.io.File(noBackupFilesDir, "tots")
            val launch = runCatching { TotsRunner.launchConfig(p, baseDir) }.getOrElse { error ->
                fatal("ToTS: ${error.message ?: UiText.get(R.string.ui_nevernaya_konfiguratsiya)}")
                return@thread
            }
            val builder = Builder()
                .setSession("FrameCraft ToTS")
                .setMtu(launch.mtu)
                .addAddress(launch.virtualIp, 32)
            applyRouting(builder, cfg.settings.routing)
            val dns = p.dns.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
            addTunDnsServers(builder, dns)
            applyRoutingPackages(builder, cfg.settings.routing)
            applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { error ->
                fatal("TUN: establish(): ${error.message ?: error.javaClass.simpleName}")
                return@thread
            } ?: run {
                fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
                return@thread
            }
            tun = fd
            onTunUp()
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            val session = TotsRunner.start(this, p, fd, onLog = { line ->
                CoreController.log("[tots] $line")
            }).getOrElse { error ->
                runCatching { fd.close() }
                if (tun === fd) tun = null
                fatal("ToTS: ${error.message ?: UiText.get(R.string.ui_yadro_ne_zapustilos)}")
                return@thread
            }
            if (stopping) {
                TotsRunner.stop()
                runCatching { fd.close() }
                if (tun === fd) tun = null
                return@thread
            }
            totsSession = session
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            CoreController.setTunReady(launch.virtualIp, dns.firstOrNull().orEmpty(), launch.mtu)
            updateNotification(UiText.get(R.string.ui_tots_podklyuchen, launch.virtualIp))
            CoreController.log(UiText.get(R.string.ui_tots_podklyucheno_ip_mtu, launch.virtualIp, launch.mtu))
            AutoProbe.run(cfg.settings)
            thread(name = "framecraft-tots-watch", isDaemon = true) {
                while (!stopping && TotsRunner.isRunning() && tun === fd) {
                    if (!sleepQuietly(1000)) return@thread
                }
                if (!stopping) {
                    val reason = TotsRunner.currentError().ifBlank { UiText.get(R.string.ui_yadro_tots_ostanovilos) }
                    TotsRunner.stop()
                    fatal(reason)
                }
            }
        }
    }

    private fun startXray(cfg: AppConfig) {
        thread(name = "framecraft-xray", isDaemon = true) {
            CoreController.markConnecting("Ray", "xray", XrayCatalog.label(cfg.settings.xrayMode))
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (stopping) return@thread
            val force = xrayForceRefresh
            xrayForceRefresh = false
            val session = XrayRuntime.start(
                context = this,
                settings = cfg.settings,
                wifiNetwork = BaseSmartPicker.isWifi(this),
                forceRefresh = force,
                masqueCallback = this,
                onLog = { line -> CoreController.log("[ray] $line") },
                onBalancer = { alive, total -> onXrayBalancer(alive, total) },
            ).getOrElse { error ->
                if (!stopping && !userStopped) fatal("Ray: ${error.message ?: UiText.get(R.string.ui_ne_udalos_zapustit)}")
                return@thread
            }
            if (stopping || userStopped) {
                runCatching { session.launch.close() }
                return@thread
            }
            xraySession = session
            xrayProbeFailures = 0
            CoreController.updatePipeline(provider = PipelineStepState.OK)
            val opened = openXrayTun(cfg, session)
            if (opened.isFailure) {
                runCatching { session.launch.close() }
                xraySession = null
                if (stopping || userStopped) return@thread
                fatal("Ray: ${opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004)}")
                return@thread
            }
            CoreController.updatePipeline(carrier = PipelineStepState.OK, auth = PipelineStepState.OK)
            CoreController.log(UiText.get(R.string.ui_ray_podklyucheno, session.label))
            updateNotification(UiText.get(R.string.ui_ray_podklyuchen, session.label))
            AutoProbe.run(cfg.settings, session.launch.socksPort, session.launch.username, session.launch.password)
            startXrayWatchdog()
        }
    }

    private fun onXrayBalancer(alive: Int, total: Int) {
        if (xrayAlive == alive) return
        xrayAlive = alive
        CoreController.log(UiText.get(R.string.ui_ray_rabochie_klyuchi_iz, alive, total))
    }

    private fun openXrayTun(cfg: AppConfig, session: XraySession): Result<Unit> = synchronized(nativeLock) {
        if (tun != null || stopping) {
            return@synchronized Result.failure(
                if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
            )
        }
        val mtu = BASE_MTU
        val builder = Builder()
            .setSession("FrameCraft Ray")
            .setMtu(mtu)
            .addAddress("198.18.0.1", 32)
        addTunDnsServers(builder, listOf("198.18.0.2"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
            }
        }
        val routing = cfg.settings.routing
        applyRouting(builder, routing)
        applyRoutingPackages(builder, routing)
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
        } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
        tun = fd
        onTunUp()
        hevOn = false
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        if (stopping || userStopped) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        val launch = session.launch
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(launch.socksPort, mtu, launch.username, launch.password),
                fd.fd,
            )
        }.getOrElse { e ->
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_ne_zapustilsya, e.message ?: e.javaClass.simpleName)))
        }
        if (rc != 0) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_vernul_kod, rc)))
        }
        hevOn = true
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
        CoreController.log(UiText.get(R.string.ui_ray_tun_gotov_mtu, mtu))
        startTorStats()
        Result.success(Unit)
    }

    private fun startXrayWatchdog() {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-xray-watch", isDaemon = true) {
            var lastCheck = 0L
            while (!stopping && hevOn) {
                if (!sleepQuietly(if (screenInteractive()) 5_000L else 10_000L)) return@thread
                val current = xraySession ?: break
                if (!current.launch.isAlive()) {
                    if (!stopping && !userStopped) {
                        fatal("Ray: ${current.launch.lastError.ifBlank { UiText.get(R.string.ui_yadro_ostanovilos) }}")
                    }
                    break
                }
                if (networkDown) continue
                val now = System.currentTimeMillis()
                if (now - lastCheck < if (screenInteractive()) 20_000L else 45_000L) continue
                lastCheck = now
                val launch = current.launch
                val healthy = XrayProbeSelector.healthyAt(
                    launch.socksPort, launch.username, launch.password, current.probeIndex, 5_000,
                )
                if (healthy) {
                    xrayProbeFailures = 0
                    continue
                }
                val working = XrayProbeSelector.firstWorkingIndex(
                    launch.socksPort, launch.username, launch.password, current.probeIndex, 5_000,
                )
                if (working != null) {
                    XrayStore(this).saveProbeIndex(working)
                    CoreController.log(UiText.get(R.string.ui_ray_proverka_soedineniya_pereklyuchenie))
                    val switched = XrayRuntime.switchProbe(
                        this, current, working,
                        onLog = { line -> CoreController.log("[ray] $line") },
                        onBalancer = { alive, total -> onXrayBalancer(alive, total) },
                    )
                    if (switched.isFailure) {
                        fatal("Ray: ${switched.exceptionOrNull()?.message ?: UiText.get(R.string.ui_proverka_soedineniya_ne_vypolnena)}")
                        break
                    }
                    xraySession = switched.getOrNull()
                    xrayProbeFailures = 0
                    CoreController.log(UiText.get(R.string.ui_ray_proverka_soedineniya_obnovlena))
                    continue
                }
                xrayProbeFailures++
                CoreController.log(UiText.get(R.string.ui_ray_net_otveta_cherez_uzel_popytka, xrayProbeFailures))
                if (xrayProbeFailures >= 2) {
                    xrayForceRefresh = true
                    scheduleReconnect(UiText.get(R.string.ui_ray_soedineniya_ne_otvechayut), fast = true)
                    break
                }
            }
        }
    }

    private fun startNativeCarrier(p: Profile, cfg: AppConfig) {
        thread(name = "framecraft-carrier", isDaemon = true) {
            CoreController.markConnecting(p.name.ifBlank { p.protocol }, p.protocol, "")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (stopping) return@thread
            dev.framecraft.app.tor.HevTunnel.ensure(this)
            if (!dev.framecraft.app.tor.HevTunnel.available) {
                fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}")
                return@thread
            }
            val dns = dev.framecraft.app.network.FrameCraftNetworkHelper.dnsServers(this)
                .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
            val res = CarrierManager.start(this, p, dns)
            if (stopping) {
                CarrierManager.stop()
                return@thread
            }
            res.onFailure { e ->
                if (!stopping) fatal("${p.protocol}: ${e.message ?: UiText.get(R.string.ui_ne_udalos_zapustit_carrier)}")
                return@thread
            }
            val socksPort = res.getOrNull() ?: return@thread
            val opened = openNativeTunResult(p, cfg, socksPort)
            if (opened.isFailure) {
                CarrierManager.stop()
                if (stopping || userStopped) return@thread
                fatal(opened.exceptionOrNull()?.message ?: UiText.get(R.string.ui_tun_ne_podnyalsya_5b1004))
                return@thread
            }
            if (stopping) return@thread
            thread(name = "framecraft-carrier-watch", isDaemon = true) {
                while (!stopping && CarrierManager.isRunning() && hevOn) {
                    if (!sleepQuietly(3000)) return@thread
                }
                if (!stopping) {
                    val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ostanovilsya, p.protocol) }
                    CarrierManager.markDead(err)
                    fatal(err)
                }
            }
        }
    }

    private fun startDns(manual: Profile?, cfg: AppConfig) {
        val auto = cfg.settings.dnsAuto
        val session = synchronized(this) {
            dnsSession += 1
            dnsSession
        }
        dnsRotating = false
        thread(name = "framecraft-dns", isDaemon = true) {
            CoreController.markConnecting("DNS", "dns", if (auto) "auto" else "dns")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (dnsStale(session)) return@thread
            val res = DnsRouter.connect(this, cfg, manual) { candidate ->
                establishDnsCandidate(candidate, cfg, session)
            }
            res.onSuccess { connected ->
                if (dnsStale(session)) return@onSuccess
                dnsActiveId = connected.id
                CoreController.updatePipeline(
                    provider = PipelineStepState.OK,
                    carrier = PipelineStepState.OK,
                    auth = PipelineStepState.OK,
                )
                startDnsHealthWatch(session, connected, auto)
            }.onFailure { e ->
                if (e !is DnsRouter.Cancelled && !dnsStale(session)) {
                    fatal("DNS: ${e.message ?: UiText.get(R.string.ui_net_podhodyaschih_klyuchey)}")
                }
            }
        }
    }

    private fun dnsStale(session: Int): Boolean = session != dnsSession || stopping || userStopped

    private fun selectedDnsProfile(cfg: AppConfig): Profile? {
        val profiles = cfg.profiles.filter { it.compatibleWithMode("dns") }
        return profiles.firstOrNull { it.id == cfg.activeId } ?: profiles.firstOrNull()
    }

    private fun establishDnsCandidate(p: Profile, cfg: AppConfig, session: Int): Result<Unit> {
        if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
        CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
        CoreController.markConnecting(p.name.ifBlank { p.protocol }, "dns", p.protocol)
        runCatching { dev.framecraft.app.tor.HevTunnel.ensure(this) }
        if (!dev.framecraft.app.tor.HevTunnel.available) {
            return Result.failure(
                IllegalStateException("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }}"),
            )
        }
        if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
        if (!CarrierManager.isRunning()) {
            val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ne_zapustilsya, p.protocol) }
            return Result.failure(IllegalStateException(err))
        }
        val socksPort = CarrierManager.currentSocksPort()
        if (socksPort !in 1..65535) {
            return Result.failure(IllegalStateException(UiText.get(R.string.ui_carrier_port_socks5_ne_otkryt, p.protocol)))
        }
        val opened = openNativeTunResult(p, cfg, socksPort)
        if (opened.isFailure) {
            if (!dnsStale(session)) stopNativeSession()
            if (dnsStale(session)) return Result.failure(DnsRouter.Cancelled())
            return opened
        }
        return Result.success(Unit)
    }

    private fun probeDnsSocks(port: Int, user: String, pass: String): Boolean {
        if (port !in 1..65535) return false
        for (url in ProbePolicy.connectivityUrls.take(2)) {
            val ok = runCatching {
                val res = Socks5Wire.request(
                    port, user, pass, url,
                    maxBody = 32,
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 6_000,
                    totalTimeoutMs = 8_000L,
                )
                ProbePolicy.isReachableResponse(res.code)
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun startDnsHealthWatch(session: Int, profile: Profile, auto: Boolean) {
        thread(name = "framecraft-dns-watch", isDaemon = true) {
            var fails = 0
            var nextProbe = System.currentTimeMillis() + 8_000L
            while (!dnsStale(session) && hevOn) {
                val interactive = screenInteractive()
                if (!sleepQuietly(if (interactive) 3_000L else 10_000L)) return@thread
                if (dnsStale(session) || !hevOn) return@thread
                if (!CarrierManager.isRunning()) {
                    val err = CarrierManager.state.value.error.ifBlank { UiText.get(R.string.ui_carrier_ostanovilsya, profile.protocol) }
                    if (auto) {
                        CoreController.log(UiText.get(R.string.ui_dns_router_507d13, err))
                        rotateDns(err)
                    } else {
                        CarrierManager.markDead(err)
                        fatal(err)
                    }
                    return@thread
                }
                val hevAlive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }.getOrDefault(true)
                if (!hevAlive) {
                    val err = UiText.get(R.string.ui_soedinenie_ostanovleno)
                    if (auto) rotateDns(err) else fatal(err)
                    return@thread
                }
                if (networkDown) continue
                val now = System.currentTimeMillis()
                if (now < nextProbe) continue
                nextProbe = now + if (!interactive) 30_000L else if (auto) 20_000L else 15_000L
                val creds = CarrierManager.currentCredentials()
                if (probeDnsSocks(CarrierManager.currentSocksPort(), creds?.username.orEmpty(), creds?.password.orEmpty())) {
                    fails = 0
                    continue
                }
                fails++
                val label = profile.name.ifBlank { profile.protocol }
                CoreController.log(UiText.get(R.string.ui_dns_proverka_ne_proshla_2, fails, label))
                if (fails >= 2) {
                    if (auto) rotateDns(UiText.get(R.string.ui_klyuch_ne_otvechaet)) else fatal(UiText.get(R.string.ui_dns_ne_otvechaet))
                    return@thread
                }
            }
        }
    }

    private fun rotateDns(reason: String) {
        if (stopping || userStopped || dnsRotating) return
        val cfg = FrameCraftStore(this).load()
        if (!cfg.settings.dnsAuto) {
            fatal(UiText.get(R.string.ui_dns_ne_otvechaet))
            return
        }
        val failedId = dnsActiveId
        dnsRotating = true
        CoreController.log(UiText.get(R.string.ui_dns_router_pereklyuchenie, reason))
        thread(name = "framecraft-dns-rotate", isDaemon = true) {
            try {
                if (stopping || userStopped) return@thread
                stopNativeSession()
                dnsActiveId = ""
                if (stopping || userStopped) return@thread
                val session = synchronized(this@FrameCraftVpnService) {
                    dnsSession += 1
                    dnsSession
                }
                val manual = selectedDnsProfile(cfg)
                CoreController.markConnecting("DNS", "dns", "auto")
                CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
                Telemetry.reset()
                val res = DnsRouter.connect(this@FrameCraftVpnService, cfg, manual, rotateFrom = failedId) { candidate ->
                    establishDnsCandidate(candidate, cfg, session)
                }
                res.onSuccess { connected ->
                    if (dnsStale(session)) return@onSuccess
                    dnsActiveId = connected.id
                    CoreController.updatePipeline(
                        provider = PipelineStepState.OK,
                        carrier = PipelineStepState.OK,
                        auth = PipelineStepState.OK,
                    )
                    startDnsHealthWatch(session, connected, auto = true)
                }.onFailure { e ->
                    if (e !is DnsRouter.Cancelled && !dnsStale(session)) {
                        fatal("DNS: ${e.message ?: UiText.get(R.string.ui_net_podhodyaschih_klyuchey)}")
                    }
                }
            } finally {
                dnsRotating = false
            }
        }
    }

    private fun cleanupNativeTun(fd: ParcelFileDescriptor? = null) {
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

    private fun stopNativeSession() {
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

    private fun systemUnderlying(): Boolean =
        activeModeKey != BaseModeCatalog.MOZILLA &&
            activeModeKey != BaseModeCatalog.PSIPHON &&
            (modeUnderlyingSystem || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)

    private fun applyUnderlying(builder: Builder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { builder.setUnderlyingNetworks(null) }
            return
        }
        val n = defaultNetwork ?: physicalNetwork() ?: return
        defaultNetwork = n
        runCatching { builder.setUnderlyingNetworks(arrayOf(n)) }
    }

    private fun openNativeTunResult(p: Profile, cfg: AppConfig, socksPort: Int): Result<Unit> = synchronized(nativeLock) {
        if (tun != null || stopping) {
            return@synchronized Result.failure(
                if (stopping) DnsRouter.Cancelled() else IllegalStateException(UiText.get(R.string.ui_tun_uzhe_otkryt)),
            )
        }
        val mtu = p.mtu.takeIf { it in 1281..1500 } ?: 1500
        val builder = Builder()
            .setSession("FrameCraft ${p.protocol}")
            .setMtu(mtu)
            .addAddress("198.18.0.1", 32)
        addTunDnsServers(builder, listOf("198.18.0.2"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
            }
        }
        val routing = cfg.settings.routing
        applyRouting(builder, routing)
        applyRoutingPackages(builder, routing)
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            return@synchronized Result.failure(IllegalStateException("TUN: establish(): ${e.message ?: e.javaClass.simpleName}"))
        } ?: return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_tun_establish_vernul_null)))
        tun = fd
        onTunUp()
        hevOn = false
        if (!sleepQuietly(NATIVE_FD_LISTEN_MS)) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        if (stopping || userStopped) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(DnsRouter.Cancelled())
        }
        val creds = CarrierManager.currentCredentials()
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu, creds?.username.orEmpty(), creds?.password.orEmpty()),
                fd.fd,
            )
        }.getOrElse { e ->
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_ne_zapustilsya, e.message ?: e.javaClass.simpleName)))
        }
        if (rc != 0) {
            cleanupNativeTun(fd)
            return@synchronized Result.failure(IllegalStateException(UiText.get(R.string.ui_hev_vernul_kod, rc)))
        }
        hevOn = true
        val isDns = NativeCarrierRegistry.isDnsProtocol(p.protocol)
        if (isDns && cfg.settings.dnsHttpProxyEnabled) {
            startDnsHttpProxy(cfg.settings.dnsHttpProxyPort, socksPort, creds?.username.orEmpty(), creds?.password.orEmpty())
        }
        val tag = if (isDns) "dns" else "carrier"
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
        CoreController.log(UiText.get(R.string.ui_hev_socks5_tunnel_zapuschen_na_socks_127_0_0_1, tag, p.protocol, socksPort))
        updateNotification(UiText.get(R.string.ui_podklyuchen_4425e0, p.protocol))
        CoreController.log(UiText.get(R.string.ui_tun_gotov_mtu_a2c5aa, tag, p.protocol, mtu))
        startTorStats()
        AutoProbe.run(cfg.settings, socksPort, creds?.username.orEmpty(), creds?.password.orEmpty())
        Result.success(Unit)
    }

    private fun startDnsHttpProxy(listenPort: Int, socksPort: Int, userName: String, password: String) {
        val started = LocalHttpProxy.start(listenPort, socksPort, userName, password) { message ->
            CoreController.log("[gateway] $message")
        }
        if (started) {
            CoreController.log(UiText.get(R.string.ui_gateway_http_shlyuz_127_0_0_1_socks5_127_0_0_1, listenPort, socksPort))
        }
    }

    private fun stopDnsHttpProxy() {
        if (!LocalHttpProxy.isRunning()) return
        runCatching { LocalHttpProxy.stop() }
        CoreController.log(UiText.get(R.string.ui_gateway_http_shlyuz_ostanovlen))
    }

    private fun startTorStats() {
        thread(name = "framecraft-tor-stats", isDaemon = true) {
            while (!stopping && hevOn) {
                val interactive = screenInteractive()
                if (!sleepQuietly(if (interactive) 4000L else 10_000L)) return@thread
                if (!screenInteractive()) continue
                val stats = runCatching { dev.framecraft.app.tor.HevTunnel.nativeGetStats() }.getOrNull()
                    ?: continue
                if (stats.size >= 4) Telemetry.onTorBytes(stats[1], stats[3])
            }
        }
    }

    private fun startTorWatchdog() {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-tor-watch", isDaemon = true) {
            var lastProbe = System.currentTimeMillis()
            while (!stopping && hevOn) {
                if (!sleepQuietly(if (screenInteractive()) 15_000L else 30_000L)) return@thread
                if (stopping || !hevOn) break
                if (!dev.framecraft.app.tor.HevTunnel.available) break
                val alive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }
                    .getOrElse { e ->
                        CoreController.log("[ERR] hev nativeIsRunning: ${e.message ?: e.javaClass.simpleName}")
                        false
                    }
                if (!alive) {
                    reconnectTor(UiText.get(R.string.ui_soedinenie_ostanovleno))
                    break
                }
                if (networkDown) continue
                val now = System.currentTimeMillis()
                if (now - lastProbe > if (screenInteractive()) 45_000L else 90_000L) {
                    lastProbe = now
                    if (dev.framecraft.app.tor.TorEngine.probe(8000) != null) {
                        reconnectTor(UiText.get(R.string.ui_tor_ne_otvechaet))
                        break
                    }
                }
            }
        }
    }

    private fun reconnectTor(reason: String) {
        if (stopping || reconnecting) return
        reconnecting = true
        CoreController.log(UiText.get(R.string.ui_tor_perepodklyuchenie, reason))
        hevOn = false
        runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
        runCatching { dev.framecraft.app.tor.TorRouter.stop() }
        runCatching { dev.framecraft.app.tor.TorEngine.hardStop(this) }
        runCatching { tun?.close() }
        tun = null
        thread(name = "framecraft-tor-reconnect", isDaemon = true) {
            try {
                val cfg = FrameCraftStore(this).load()
                val p = torProfileFor(cfg) ?: torProfile ?: return@thread
                torProfile = p
                CoreController.markConnecting("Tor", "tor", "tor")
                CoreController.beginPipeline(
                    cfg.settings.connectionPipelineEnabled,
                    provider = PipelineStepState.RUNNING,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                val res = dev.framecraft.app.tor.TorRouter.connect(this, cfg, p) {
                    if (stopping) throw dev.framecraft.app.tor.TorRouter.Cancelled()
                    openTorTun(p, cfg)
                }
                res.onFailure { e ->
                    if (e !is dev.framecraft.app.tor.TorRouter.Cancelled && !stopping) fatal("Tor: ${e.message}")
                }
            } finally {
                reconnecting = false
            }
        }
    }

    private fun registerNetworkCallback() {
        if (netCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (stopping || userStopped || isVpnNetwork(network)) return
                runCatching { refreshNetwork() }
            }

            override fun onLost(network: Network) {
                if (stopping || userStopped || isVpnNetwork(network)) return
                runCatching { refreshNetwork() }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (stopping || userStopped || isVpnNetwork(network)) return
                runCatching { refreshNetwork() }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                if (stopping || userStopped || isVpnNetwork(network)) return
                runCatching { refreshNetwork() }
            }

            override fun onUnavailable() {
                if (stopping || userStopped) return
                runCatching { refreshNetwork() }
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cm.registerBestMatchingNetworkCallback(request, cb, mainHandler)
            } else {
                cm.registerNetworkCallback(request, cb)
            }
        }
        netCallback = cb
    }

    private fun transportKey(network: Network?): String {
        if (network == null) return ""
        val cm = getSystemService(ConnectivityManager::class.java) ?: return "${network.hashCode()}:0"
        val c = cm.getNetworkCapabilities(network) ?: return "${network.hashCode()}:0"
        val t = when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 4
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 3
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
            else -> 1
        }
        return "${network.hashCode()}:$t"
    }

    private fun refreshNetwork() {
        synchronized(networkLock) {
        val best = physicalNetwork()
        if (best == null) {
            if (defaultNetwork != null) {
                defaultNetwork = null
                lastNetKey = ""
                underlyingGen += 1
                if (masqueActive()) {
                    runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
                }
                if (!systemUnderlying()) runCatching { setUnderlyingNetworks(null) }
            }
            lastLinkKey = ""
            if (!networkDown) {
                networkDown = true
                CoreController.log(UiText.get(R.string.ui_net_set_propala_zhdu_vosstanovleniya))
                runCatching { TgProxy.onNetworkChanged() }
                if (activeModeKey == BaseModeCatalog.MOZILLA) notifyMozillaNetwork(false)
            }
            return
        }
        val key = transportKey(best)
        val wasDown = networkDown
        val prev = lastNetKey
        val cm = getSystemService(ConnectivityManager::class.java)
        val lp = runCatching { cm?.getLinkProperties(best) }.getOrNull()
        val linkKey = lp?.let { prop ->
            val dns = prop.dnsServers.joinToString(",") { it.hostAddress.orEmpty() }
            "${prop.interfaceName.orEmpty()}:$dns"
        }.orEmpty()
        val linkChanged = prev.isNotEmpty() && lastLinkKey.isNotBlank() && lastLinkKey != linkKey
        defaultNetwork = best
        lastNetKey = key
        lastLinkKey = linkKey
        if (!systemUnderlying()) runCatching { setUnderlyingNetworks(arrayOf(best)) }
        networkDown = false
        if (prev.isNotEmpty() && prev == key && !wasDown && !linkChanged) return
        if (prev.isEmpty() && !wasDown) return
        val reason = when {
            prev.isEmpty() || wasDown -> UiText.get(R.string.ui_set_vernulas)
            prev.substringAfter(':') != key.substringAfter(':') -> UiText.get(R.string.ui_smena_seti_wi_fi_mobilnaya)
            linkChanged -> UiText.get(R.string.ui_set_parametry_podklyucheniya)
            else -> UiText.get(R.string.ui_set_izmenilas)
        }
        underlyingGen += 1
        if (masqueActive()) {
            runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
        }
        CoreController.log("[net] $reason")
        runCatching { TgProxy.onNetworkChanged() }
        runCatching { ProbeRunner.onNetworkChanged() }
        if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) {
            notifyMozillaNetwork(true)
        } else {
            scheduleNetworkSettle(reason)
        }
        }
    }

    private fun scheduleNetworkSettle(reason: String) {
        val gen = ++netGen
        thread(name = "framecraft-net-settle", isDaemon = true) {
            if (!sleepQuietly(2200)) return@thread
            if (stopping || userStopped || gen != netGen) return@thread
            runCatching { handleNetworkSettle(reason) }
        }
    }

    private fun currentSettings(): AppSettings {
        val loaded = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        if (loaded != null) appSettings = loaded
        return loaded ?: appSettings ?: AppSettings()
    }

    private fun handleNetworkSettle(reason: String) {
        val s = currentSettings()
        if (!s.keepConnected) return
        val rayMode = s.netMode == "ray" || s.netMode == "xray"
        val torMode = s.netMode == "tor" || torProfile?.carrier == "tor"
        if (torMode) {
            if (hevOn) {
                if (dev.framecraft.app.tor.TorEngine.probe() != null) reconnectTor(UiText.get(R.string.ui_set_3857fe, reason))
            } else if (!reconnecting && reconnectThread?.isAlive != true) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            }
            return
        }
        if (rayMode) {
            if (hevOn || xraySession != null) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            } else if (!reconnecting && reconnectThread?.isAlive != true) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            }
            return
        }
        if (s.netMode == "base") {
            if (baseOn || BaseEngine.isRunning()) {
                reconnectBase(UiText.get(R.string.ui_set_3857fe, reason))
            } else if (modeOn && masqueSession) {
                runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
                runCatching { MasqueNativeEngine.nativeRequestRecovery() }
            } else if (modeOn && WarpEngine.isRunning()) {
                WarpEngine.stop()
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            } else if (activeMode(s) == BaseModeCatalog.AETHER && (hevOn || aetherLaunch?.process?.isAlive == true)) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            } else if (activeMode(s) == BaseModeCatalog.MOZILLA && (hevOn || modeOn)) {
                notifyMozillaNetwork(true)
            } else if (activeMode(s) == BaseModeCatalog.PSIPHON && (hevOn || modeOn)) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            } else if (activeMode(s) == BaseModeCatalog.LANTERN && modeOn && !LanternEngine.isRunning) {
                scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
            }
            return
        }
        if (CoreController.isRunning() || CarrierManager.isRunning() || TotsRunner.isRunning() || hevOn || tun != null) {
            scheduleReconnect(UiText.get(R.string.ui_set_3857fe, reason), fast = true)
        }
    }

    private fun addTunDnsServers(
        builder: Builder,
        servers: List<String>,
        addRoutes: Boolean = false,
    ) {
        val effective = SystemDnsPolicy.vpnDnsServers(this, servers.filter { it.isNotBlank() })
        effective.forEach { server ->
            runCatching { builder.addDnsServer(server) }
            if (addRoutes) {
                when {
                    server.contains(':') -> runCatching { builder.addRoute(server, 128) }
                    server.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) -> runCatching { builder.addRoute(server, 32) }
                }
            }
        }
    }

    private fun applyRouting(
        builder: Builder,
        split: dev.framecraft.app.data.SplitTunnel,
        tunnelIpv6: Boolean = false,
    ) {
        val resolved = runCatching { DomainRouteResolver.resolve(this, split.domains) }.getOrDefault(emptyList())
        val systemDns = SystemDnsPolicy.bypassAddresses(this)
        val all = BypassRoutes.parseCidrs(split.cidrs + resolved + systemDns)
        val v4 = all.filter { it.family == 4 }
        val v6 = all.filter { it.family == 6 }
        if (Build.VERSION.SDK_INT >= 33) {
            builder.addRoute("0.0.0.0", 0)
            if (tunnelIpv6) builder.addRoute("::", 0)
            all.forEach { c ->
                runCatching {
                    builder.excludeRoute(IpPrefix(InetAddress.getByAddress(c.bytes), c.prefix))
                }
            }
        } else {
            if (v4.isEmpty()) {
                builder.addRoute("0.0.0.0", 0)
            } else {
                val allowed = BypassRoutes.allowedRoutesExcluding(v4, 4)
                if (allowed.isEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                } else {
                    allowed.forEach { c -> runCatching { builder.addRoute(c.toAddressString(), c.prefix) } }
                }
            }
            if (tunnelIpv6) {
                if (v6.isEmpty()) {
                    builder.addRoute("::", 0)
                } else {
                    val allowedV6 = BypassRoutes.allowedRoutesExcluding(v6, 6)
                    if (allowedV6.isEmpty()) {
                        builder.addRoute("::", 0)
                    } else {
                        allowedV6.forEach { c -> runCatching { builder.addRoute(c.toAddressString(), c.prefix) } }
                    }
                }
            }
        }
        if (split.domains.isNotEmpty()) {
            CoreController.log(UiText.get(R.string.ui_routing_domeny_ip, split.domains.size, resolved.size))
        }
        if (split.cidrs.isNotEmpty()) {
            CoreController.log("[routing] CIDR: ${split.cidrs.size} · IPv4 ${v4.size} · IPv6 ${v6.size}")
        }
    }

    private fun applyRoutingPackages(
        builder: Builder,
        split: dev.framecraft.app.data.SplitTunnel,
        allowSelf: Boolean = false,
    ) {
        when (split.mode) {
            "include" -> {
                val targets = split.packages.filter { it != packageName }.distinct()
                if (targets.isEmpty()) {
                    disallowAllApps(builder, allowSelf)
                } else {
                    targets.forEach { pkg ->
                        runCatching { builder.addAllowedApplication(pkg) }
                            .onFailure { CoreController.log(UiText.get(R.string.ui_routing_prilozhenie_ne_naydeno, pkg)) }
                    }
                    if (allowSelf) runCatching { builder.addAllowedApplication(packageName) }
                }
            }
            "exclude" -> {
                if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
                split.packages.filter { it != packageName }.distinct().forEach { pkg ->
                    runCatching { builder.addDisallowedApplication(pkg) }
                }
            }
            else -> if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
        }
    }

    private fun disallowAllApps(builder: Builder, allowSelf: Boolean = false) {
        if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
        val installed = runCatching {
            packageManager.getInstalledApplications(0).map { it.packageName }
        }.getOrDefault(emptyList())
        installed.filter { it != packageName }.forEach { pkg ->
            runCatching { builder.addDisallowedApplication(pkg) }
        }
    }

    private fun openTun(split: dev.framecraft.app.data.SplitTunnel, ip: String, dns: String, mtu: Int, blockIPv6: Boolean) {
        if (tun != null || stopping) return
        val builder = Builder()
            .setSession("FrameCraft")
            .setMtu(mtu.coerceIn(576, 1500))
            .addAddress(ip, 32)

        var useIpv6 = false
        if (blockIPv6) {
            useIpv6 = runCatching {
                builder.addAddress("fd00:77::2", 128)
                true
            }.getOrDefault(false)
        }
        applyRouting(builder, split, tunnelIpv6 = useIpv6)

        val dnsList = dns.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("1.1.1.1", "1.0.0.1") }
        addTunDnsServers(builder, dnsList)

        applyRoutingPackages(builder, split)

        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
            return
        }
        tun = fd
        onTunUp()
        bridge = TunBridge(fd, 9000).also { it.start() }
        CoreController.setTunReady(ip)
        updateNotification(UiText.get(R.string.ui_podklyucheno_70db59, ip))
    }

    private fun openWgTun(p: Profile, b64: String) {
        if (tun != null || stopping) return
        val ini = runCatching {
            String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
        }.getOrElse {
            fatal(UiText.get(R.string.ui_wgconf_ne_dekodiruetsya))
            return
        }
        val wg = WgConfig.parse(ini)
        if (wg.address.isBlank()) {
            fatal(UiText.get(R.string.ui_wgconf_bez_adresa))
            return
        }
        val blockIPv6 = FrameCraftStore(this).load().settings.blockIPv6
        val builder = Builder()
            .setSession("FrameCraft")
            .setMtu(wg.mtu.coerceIn(576, 1500))
        var hasV6 = false
        for (addr in wg.addresses) {
            val ip = addr.substringBefore("/")
            val v6 = ip.contains(":")
            val prefix = addr.substringAfter("/", if (v6) "128" else "32").toIntOrNull() ?: if (v6) 128 else 32
            runCatching { builder.addAddress(ip, prefix) }.onSuccess { if (v6) hasV6 = true }
        }
        var useIpv6 = hasV6
        if (!hasV6 && blockIPv6) {
            useIpv6 = runCatching {
                builder.addAddress("fd00:77::2", 128)
                true
            }.getOrDefault(false)
        }
        val routing = FrameCraftStore(this).load().settings.routing
        applyRouting(builder, routing, tunnelIpv6 = useIpv6)
        val dnsList = wg.dns.ifEmpty { p.dns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") } }
        addTunDnsServers(builder, dnsList)
        applyRoutingPackages(builder, routing)

        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
            return
        }
        tun = fd
        onTunUp()
        if (!CoreController.serveTunFd(CoreController.tunSockPath(this), fd)) {
            fatal(UiText.get(R.string.ui_tun_fd_ne_doshel_do_yadra))
            return
        }
        CoreController.setTunReady(wg.address)
        CoreController.log(UiText.get(R.string.ui_ok_wireguard_podnyat, wg.address))
        updateNotification(UiText.get(R.string.ui_podklyucheno_70db59, wg.address))
    }

    @Synchronized
    private fun stopTunnel(preserveError: Boolean) {
        val wasMozilla = activeModeKey == BaseModeCatalog.MOZILLA
        val wasPsiphon = activeModeKey == BaseModeCatalog.PSIPHON
        val wasLantern = activeModeKey == BaseModeCatalog.LANTERN
        stopping = true
        runCatching { DnsRouter.stop() }
        synchronized(this) {
            baseSession += 1
            dnsSession += 1
        }
        dnsRotating = false
        dnsActiveId = ""
        synchronized(networkLock) {
            netGen += 1
            networkDown = false
            defaultNetwork = null
            lastNetKey = ""
            runCatching { setUnderlyingNetworks(null) }
        }
        closeBlocker()
        releaseLocks()
        watchdog?.interrupt()
        watchdog = null
        synchronized(nativeLock) {
            val hadHev = hevOn
            hevOn = false
            baseOn = false
            PsiphonSocksFront.stop()
            stopDnsHttpProxy()
            if (hadHev) runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
            runCatching { BaseEngine.stop() }
            runCatching { WarpEngine.stop() }
            stopPsiphonWarp()
            runCatching { WarpEngine.stopMasque() }
            runCatching { AetherEngine.stop(aetherLaunch) }
            aetherLaunch = null
            modeOn = false
            masqueSession = false
            modeUnderlyingSystem = false
            hybridFallbackUsed = false
            chainFallbackUsed = false
            hybridEnrollStarted = false
            activeModeKey = ""
            baseActiveId = ""
            val currentBridge = bridge
            bridge = null
            runCatching { currentBridge?.stop() }
            CoreController.onWgConf = null
            runCatching { dev.framecraft.app.tor.TorRouter.stop() }
            runCatching { dev.framecraft.app.tor.TorEngine.hardStop(this) }
            runCatching { CarrierManager.stop() }
            totsSession = null
            runCatching { TotsRunner.stop() }
            xraySession = null
            xrayAlive = -1
            xrayProbeFailures = 0
            runCatching { XrayRuntime.stop() }
            runCatching { tun?.close() }
            tun = null
            lanternHealthRecovery = false
            lanternVerified = false
            lanternDeaths = 0
            ProbeRunner.reset()
        }
        if (wasMozilla) MozillaService.disconnectVpn()
        if (wasPsiphon) runCatching { PsiphonService.stop() }
        if (wasLantern) runCatching { LanternEngine.shutdown() }
        runCatching { CoreController.stop(preserveError = preserveError) }
    }

    override fun onRevoke() {
        userStopped = true
        stopping = true
        blocking = false
        cancelReconnect()
        closeBlocker()
        runCatching { DnsRouter.stop() }
        syncTgProxyOnVpnStop()
        setDesiredRunning(this, false)
        KeepAliveReceiver.cancelVpnRevive(this)
        val gen = lifecycleSeq.incrementAndGet()
        dispatchStop(gen, preserveError = false, allowKillSwitch = false)
    }

    private fun startBlocker(): Boolean {
        if (VpnService.prepare(this) != null) return false
        closeBlocker()
        val builder = Builder()
            .setSession("FrameCraft kill switch")
            .setMtu(1280)
            .addAddress("10.111.0.2", 32)
            .addRoute("0.0.0.0", 0)
        runCatching {
            builder.addAddress("fd00:111::2", 128)
            builder.addRoute("::", 0)
        }
        runCatching { builder.addDisallowedApplication(packageName) }
        applyUnderlying(builder)
        val fd = runCatching { builder.establish() }.getOrNull() ?: return false
        blockerTun = fd
        blocking = true
        releaseLocks()
        val notif = blockerNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIF_ID, notif)
        }
        CoreController.log(UiText.get(R.string.ui_killswitch_internet_priostanovlen_bez_soedineniy))
        return true
    }

    private fun closeBlocker() {
        val fd = blockerTun ?: return
        blockerTun = null
        runCatching { fd.close() }
    }

    private fun blockerNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val unlock = PendingIntent.getService(
            this, 2, Intent(this, FrameCraftVpnService::class.java).setAction(ACTION_UNBLOCK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("FrameCraft")
            .setContentText(UiText.get(R.string.ui_zaschita_priostanovlena_soedinenie_vyklyucheno))
            .setSmallIcon(R.drawable.ic_framecraft_notify)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.ic_framecraft_large))
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, UiText.get(R.string.ui_vozobnovit_zaschitu), unlock).build())
            .setOngoing(true)
            .build()
    }

    private fun startProtectServer() {
        runCatching {
            val server = LocalServerSocket("framecraft_protect_${android.os.Process.myUid()}")
            protectServer = server
            protectThread = thread(name = "framecraft-protect", isDaemon = true) {
                while (!protectStopped) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching {
                        client.inputStream.read()
                        val fds = client.ancillaryFileDescriptors
                        if (fds != null) {
                            for (fd in fds) {
                                runCatching {
                                    try {
                                        ParcelFileDescriptor.dup(fd).use { pfd -> protect(pfd.fd) }
                                    } finally {
                                        runCatching { android.system.Os.close(fd) }
                                    }
                                }
                            }
                        }
                    }
                    runCatching { client.close() }
                }
            }
        }
    }

    override fun onDestroy() {
        protectStopped = true
        runCatching { protectServer?.close() }
        protectServer = null
        if (activeInstance === this) activeInstance = null
        serviceRunning = false
        QuickTileService.requestSync(this)
        val revive = !userStopped && wasDesiredRunning(this) && currentSettings().keepConnected &&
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
        super.onDestroy()
    }

    private fun fatal(msg: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!control.isShutdown) {
                runCatching { control.execute { fatal(msg) } }
            }
            return
        }
        val s = currentSettings()
        if (BaseModeCatalog.normalize(s.baseMode) == BaseModeCatalog.AUTO) {
            FrameCraftStore(this).updateSettings { it.copy(modeAutoResult = "", modeAutoReason = "") }
        }
        if (userStopped || !s.keepConnected) {
            failPermanently(msg)
            return
        }
        CoreController.failPipeline()
        CoreController.log("FATAL: $msg")
        updateNotification(UiText.get(R.string.ui_oshibka_523167, msg))
        stopTunnel(preserveError = true)
        scheduleReconnect(msg)
    }

    private fun failPermanently(msg: String) {
        CoreController.failPipeline()
        CoreController.log("FATAL: $msg")
        updateNotification(UiText.get(R.string.ui_oshibka_523167, msg))
        setDesiredRunning(this, false)
        stopTunnel(preserveError = true)
        if (currentSettings().killSwitch && startBlocker()) return
        stopSelf()
    }

    private fun cancelReconnect() {
        val current = reconnectThread
        reconnectGen.incrementAndGet()
        if (current != null && current !== Thread.currentThread()) current.interrupt()
        reconnectThread = null
    }

    private fun scheduleReconnect(reason: String, fast: Boolean = false) {
        if (userStopped) return
        if (reconnectThread?.isAlive == true) {
            if (!fast) return
            reconnectThread?.interrupt()
            reconnectThread = null
        }
        val gen = reconnectGen.incrementAndGet()
        val maxMs = (appSettings?.reconnectMaxBackoffSeconds ?: 60) * 1000L
        var delay: Long
        if (fast) {
            reconnectAttempt = 0
            delay = 800L
        } else {
            val shift = reconnectAttempt.coerceAtMost(6)
            delay = (1000L shl shift).coerceAtMost(maxMs)
            delay = (delay * (0.8 + Math.random() * 0.4)).toLong().coerceIn(500L, maxMs)
            reconnectAttempt++
        }
        reconnectThread = thread(name = "framecraft-reconnect", isDaemon = true) {
            updateNotification(UiText.get(R.string.ui_perepodklyuchenie_cherez_s, delay / 1000))
            if (!sleepQuietly(delay)) return@thread
            if (userStopped || gen != reconnectGen.get()) return@thread
            CoreController.log(UiText.get(R.string.ui_lifecycle_perepodklyuchenie, reason))
            stopping = false
            if (reconnectThread === Thread.currentThread()) reconnectThread = null
            runCatching {
                ContextCompat.startForegroundService(
                    this@FrameCraftVpnService,
                    Intent(this@FrameCraftVpnService, FrameCraftVpnService::class.java).setAction(ACTION_START),
                )
            }
        }
    }

    private fun screenInteractive(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return (pm?.isInteractive ?: true) && pm?.isDeviceIdleMode != true
    }

    private fun acquireLocks(s: AppSettings) {
        releaseLocks()
        if (!screenInteractive()) return
        if (s.wakeLockEnabled) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "framecraft:tunnel").apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            }
        }
        if (s.wifiLockEnabled) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "framecraft:wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
        if (s.wakeLockEnabled && wakeLock != null) {
            lockRenew = thread(name = "framecraft-lock-renew", isDaemon = true) {
                while (!stopping && !userStopped) {
                    if (!sleepQuietly(WAKE_LOCK_RENEW_MS)) return@thread
                    if (!screenInteractive()) continue
                    if (wakeLock?.isHeld == true) runCatching { wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
                }
            }
        }
    }

    private fun onTunUp() {
        reconnectAttempt = 0
        val n = defaultNetwork ?: physicalNetwork()
        if (n != null) {
            defaultNetwork = n
            lastNetKey = transportKey(n)
            if (systemUnderlying()) {
                runCatching { setUnderlyingNetworks(null) }
            } else {
                runCatching { setUnderlyingNetworks(arrayOf(n)) }
            }
        }
    }

    private fun isVpnNetwork(network: Network): Boolean = runCatching {
        getSystemService(ConnectivityManager::class.java)
            ?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    private fun physicalNetwork(): Network? = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return null
        val active = cm.activeNetwork
        if (active != null && !isVpnNetwork(active)) {
            val c = cm.getNetworkCapabilities(active)
            if (c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return active
        }
        cm.allNetworks.filter { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && !isVpnNetwork(n) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.maxByOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            var score = 0
            if (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) score += 100
            when {
                c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> score += 40
                c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> score += 30
                c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> score += 20
            }
            score
        }
    }.getOrNull()

    private fun releaseLocks() {
        lockRenew?.interrupt()
        lockRenew = null
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun recoverAfterSleep() {
        screenOffAt = 0L
        if (stopping || userStopped) return
        val s = currentSettings()
        val alive = tunnelAlive()
        if (!alive) return
        acquireLocks(s)
        CoreController.log(UiText.get(R.string.ui_lifecycle_probuzhdenie_posle_sna_obnovlenie_seti))
        runCatching { refreshNetwork() }
        if (!networkDown) runCatching { TgProxy.onNetworkChanged() }
        if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) {
            notifyMozillaNetwork(true)
        } else if (activeModeKey == BaseModeCatalog.PSIPHON && modeOn) {
            scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
        } else if (activeModeKey == BaseModeCatalog.LANTERN && modeOn && !LanternEngine.isSessionActive()) {
            scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
        }
        if (modeOn && masqueSession) {
            underlyingGen += 1
            runCatching { MasqueNativeEngine.nativeNotifyNetworkChanged(underlyingGen) }
            runCatching { MasqueNativeEngine.nativeRequestRecovery() }
        } else if (modeOn && WarpEngine.isRunning()) {
            WarpEngine.stop()
            scheduleReconnect(UiText.get(R.string.ui_probuzhdenie_posle_sna), fast = true)
        }
        if (hevOn && (s.netMode == "tor" || torProfile?.carrier == "tor")) {
            thread(name = "framecraft-wake-tor", isDaemon = true) {
                if (!stopping && hevOn && dev.framecraft.app.tor.TorEngine.probe(6000) == null) {
                    reconnectTor(UiText.get(R.string.ui_probuzhdenie_posle_sna))
                }
            }
        }
        if (CoreController.isRunning()) runCatching { CoreController.feedLine("PROBE") }
    }

    private fun tunnelAlive(): Boolean =
        CoreController.isRunning() || hevOn || baseOn || BaseEngine.isRunning() ||
            CarrierManager.isRunning() || TotsRunner.isRunning() || modeOn || tun != null

    private fun registerIdleReceiver() {
        if (idleReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action
                val pm = getSystemService(PowerManager::class.java)
                if (action == Intent.ACTION_SCREEN_OFF) {
                    screenOffAt = System.currentTimeMillis()
                    releaseLocks()
                    runCatching { TgProxy.onScreenState(false, pm?.isPowerSaveMode == true) }
                    return
                }
                val wokeFromDoze = action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && pm?.isDeviceIdleMode == false
                val wake = action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT || wokeFromDoze
                if (wake) {
                    val powerSave = pm?.isPowerSaveMode == true || pm?.isDeviceIdleMode == true
                    runCatching { TgProxy.onScreenState(true, powerSave) }
                    if (!stopping && !userStopped && tunnelAlive()) acquireLocks(currentSettings())
                    val offAt = screenOffAt
                    val mozillaWake = activeModeKey == BaseModeCatalog.MOZILLA && modeOn
                    if (wokeFromDoze || mozillaWake || (offAt > 0L && System.currentTimeMillis() - offAt >= 15_000L)) {
                        recoverAfterSleep()
                    }
                    return
                }
                if (stopping || userStopped) return
                val alive = tunnelAlive()
                if (!alive) return
                if (action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && pm?.isDeviceIdleMode == true) {
                    releaseLocks()
                    return
                }
                if (action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_DATE_CHANGED ||
                    action == Intent.ACTION_TIMEZONE_CHANGED
                ) {
                    CoreController.log(UiText.get(R.string.ui_lifecycle_izmenilos_vremya_obnovlenie_seti))
                    runCatching { refreshNetwork() }
                    if (activeModeKey == BaseModeCatalog.MOZILLA && modeOn) notifyMozillaNetwork(true)
                    if (masqueActive()) runCatching { MasqueNativeEngine.nativeRequestRecovery() }
                    if (CoreController.isRunning()) runCatching { CoreController.feedLine("PROBE") }
                    return
                }
                if (pm?.isDeviceIdleMode == false && CoreController.isRunning()) CoreController.feedLine("PROBE")
            }
        }
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        idleReceiver = receiver
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (userStopped || !currentSettings().keepConnected) {
            userStopped = true
            stopping = true
            setDesiredRunning(this, false)
            KeepAliveReceiver.cancelVpnRevive(this)
            cancelReconnect()
            runCatching { DnsRouter.stop() }
            val gen = lifecycleSeq.incrementAndGet()
            dispatchStop(gen, preserveError = false, allowKillSwitch = false)
        } else {
            KeepAliveReceiver.scheduleVpnRevive(this, KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS)
        }
        super.onTaskRemoved(rootIntent)
    }


    private fun sleepQuietly(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (_: InterruptedException) {
        false
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "FrameCraft", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun notification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FrameCraftVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("FrameCraft")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_framecraft_notify)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.ic_framecraft_large))
            .setContentIntent(pi)
            .setDeleteIntent(KeepAliveReceiver.buildVpnRevivePendingIntent(this))
            .addAction(Notification.Action.Builder(null, UiText.get(R.string.ui_stop), stop).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, notification(text))
        QuickTileService.requestSync(this)
    }

    private fun syncTgProxyOnVpnStart() {
        FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = true) }
        TgProxyService.start(this)
    }

    private fun syncTgProxyOnVpnStop() {
        val enabled = runCatching { FrameCraftStore(this).load().settings.tgProxySyncVpn }.getOrDefault(false)
        if (!enabled) return
        FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) }
        TgProxyService.stop(this)
    }

    companion object {
        @Volatile var serviceRunning: Boolean = false
        @Volatile private var activeInstance: FrameCraftVpnService? = null
        private const val PREF_STATE = "framecraft_vpn_state"
        private const val KEY_DESIRED = "desired_running_v1"

        fun setDesiredRunning(context: Context, desired: Boolean) {
            context.applicationContext
                .getSharedPreferences(PREF_STATE, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DESIRED, desired).apply()
        }

        fun wasDesiredRunning(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREF_STATE, Context.MODE_PRIVATE)
                .getBoolean(KEY_DESIRED, false)

        fun protectExternalFd(fd: Int): Boolean {
            if (fd < 0) return false
            if (!serviceRunning) return true
            val svc = activeInstance ?: return false
            return runCatching { svc.protect(fd) }.getOrDefault(false)
        }
        const val ACTION_START = "dev.framecraft.app.START"
        const val ACTION_STOP = "dev.framecraft.app.STOP"
        const val ACTION_UNBLOCK = "dev.framecraft.app.UNBLOCK"
        private const val TOR_MTU = 8500
        private const val BASE_MTU = 1500
        private const val DELAY_FD_LISTEN_MS = 150L
        private const val NATIVE_FD_LISTEN_MS = 150L
        private const val CHANNEL = "framecraft_vpn"
        private const val NOTIF_ID = 42
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
        private const val WAKE_LOCK_RENEW_MS = 5 * 60 * 1000L
        private const val LANTERN_VERIFY_TIMEOUT_MS = 60_000L
        private const val LANTERN_VERIFY_INTERVAL_MS = 1_000L
        private const val LANTERN_PROBE_TIMEOUT_MS = 5_000
        private val LANTERN_PROBE_URLS = listOf(
            "https://1.1.1.1/cdn-cgi/trace",
            "https://www.gstatic.com/generate_204",
        )
    }
}
