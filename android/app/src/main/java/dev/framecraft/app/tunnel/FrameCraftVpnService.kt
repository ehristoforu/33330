package dev.framecraft.app.tunnel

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
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseProbe
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.DesyncProxy
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.carrier.CarrierManager
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.TotsRunner
import dev.framecraft.app.carrier.TotsSession
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode
import java.net.InetAddress
import kotlin.concurrent.thread

class FrameCraftVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var bridge: TunBridge? = null
    @Volatile private var hevOn = false
    @Volatile private var stopping = false
    @Volatile private var networkDown = false
    @Volatile private var reconnecting = false
    private var torProfile: Profile? = null
    private var watchdog: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var defaultNetwork: Network? = null
    private var lastNetKey = ""
    @Volatile private var netGen = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lockRenew: Thread? = null
    private var reconnectThread: Thread? = null
    private var idleReceiver: BroadcastReceiver? = null
    private var appSettings: AppSettings? = null
    @Volatile private var userStopped = false
    private var reconnectAttempt = 0
    private var blockerTun: ParcelFileDescriptor? = null
    @Volatile private var blocking = false
    @Volatile private var totsSession: TotsSession? = null
    @Volatile private var baseActiveId = ""
    @Volatile private var baseRotating = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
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
            userStopped = true
            stopTunnel(preserveError = false)
            val s = appSettings ?: FrameCraftStore(this).load().settings
            if (s.killSwitch && startBlocker()) return START_STICKY
            stopSelf()
            return START_NOT_STICKY
        }
        userStopped = false
        closeBlocker()
        stopTunnel(preserveError = false)
        stopping = false
        val notif = notification("Подключение…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIF_ID, notif)
        }

        val cfg = FrameCraftStore(this).load()
        appSettings = cfg.settings
        acquireLocks(cfg.settings)
        if (cfg.settings.netMode == "tor") {
            val tp = torProfileFor(cfg)
            if (tp == null) {
                fatal("нет Tor-профиля")
                return START_NOT_STICKY
            }
            startTor(tp, cfg)
            return START_STICKY
        }
        if (cfg.settings.netMode == "base") {
            startBase(cfg)
            return START_STICKY
        }
        val vpnProfiles = cfg.profiles.filter { it.compatibleWithMode(cfg.settings.netMode) }
        val p = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
        if (p == null) {
            fatal("нет активного профиля")
            return START_NOT_STICKY
        }
        if (p.carrier == "tor") {
            startTor(p, cfg)
            return START_STICKY
        }
        if (p.protocol.equals("tots", ignoreCase = true)) {
            val effective = FrameCraftStore(this).effectiveProfile(p, cfg)
            startTots(effective, cfg)
            return START_STICKY
        }
        if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) {
            val effective = FrameCraftStore(this).effectiveProfile(p, cfg)
            startNativeCarrier(effective, cfg)
            return START_STICKY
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
                val err = CoreController.state.value.error.ifBlank { "ядро остановилось" }
                fatal(err)
            }
        }
        return START_STICKY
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

    private fun startBase(cfg: dev.framecraft.app.data.AppConfig) {
        thread(name = "framecraft-base", isDaemon = true) {
            try {
                CoreController.markConnecting("Base", "base", "desync")
                CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
                Telemetry.reset()
                if (stopping) return@thread
                if (!DesyncProxy.available) {
                    fatal("движок Base не загружен")
                    return@thread
                }
                val s = cfg.settings
                val wifi = BaseSmartPicker.isWifi(this)
                val netLabel = BaseSmartPicker.networkLabel(wifi)
                val host = s.baseProbeHost.ifBlank { "www.google.com" }
                val mlStrategy = runCatching { BaseMlAnalyzer.refresh(this) }.getOrNull()
                mlStrategy?.let { CoreController.log("[base] ${it.description}") }
                val storedId = BaseSmartPicker.storedId(s, wifi).ifBlank { BaseMlAnalyzer.DYNAMIC_ID }
                var strategy = resolveBaseStrategy(storedId)
                    ?: mlStrategy
                    ?: run {
                        fatal("нет доступных стратегий")
                        return@thread
                    }
                CoreController.log("[base] сеть: $netLabel · стратегия: ${strategy.label}")
                if (s.baseAuto && !probeStrategy(strategy, host)) {
                    CoreController.log("[base] умный подбор ($netLabel)")
                    val picked = BaseEngine.smartPick(this, host) { CoreController.log(it) }
                        ?: BaseEngine.pickStrategy(this, host) { CoreController.log(it) }
                        ?: run {
                            fatal("ни одна стратегия не прошла проверку 24 КБ")
                            return@thread
                        }
                    strategy = resolveBaseStrategy(picked) ?: strategy
                    FrameCraftStore(this).updateSettings { st ->
                        BaseSmartPicker.withStrategy(st, wifi, strategy.id)
                    }
                }
                if (stopping) return@thread
                CoreController.log("[base] запуск: ${strategy.label}")
                var started = BaseEngine.start(this, strategy, strategy.sni.ifBlank { host }) == 0 &&
                    BaseEngine.waitSocks()
                if (!started) {
                    BaseEngine.stop()
                    val alternatives = BaseStrategies.candidates(this)
                        .filter { it.id != strategy.id }
                        .take(3)
                    for (alt in alternatives) {
                        if (stopping) return@thread
                        CoreController.log("[base] пробую запасную: ${alt.label}")
                        if (BaseEngine.start(this, alt, alt.sni.ifBlank { host }) == 0 && BaseEngine.waitSocks(2500)) {
                            val dl = if (s.baseAuto) BaseProbe.download(host, timeoutMs = 4000) else null
                            if (dl == null || dl.ok) {
                                strategy = alt
                                started = true
                                val detail = if (dl != null) " · ${dl.bytes} Б" else " · SOCKS OK"
                                CoreController.log("[base] запасная подошла: ${alt.label}$detail")
                                break
                            }
                            val why = if (dl != null) BaseDiagnostics.errorLabel(dl.errorKind) else "проба не выполнена"
                            CoreController.log("[base] запасная не подошла: ${alt.label} · $why")
                        }
                        BaseEngine.stop()
                    }
                }
                if (!started) {
                    fatal("движок не запустился: ${strategy.label}")
                    return@thread
                }
                baseActiveId = strategy.id
                if (strategy.id != "cmd") {
                    FrameCraftStore(this).updateSettings { st ->
                        BaseSmartPicker.withStrategy(st, wifi, strategy.id)
                    }
                }
                CoreController.updatePipeline(
                    provider = PipelineStepState.OK,
                    carrier = PipelineStepState.RUNNING,
                    auth = PipelineStepState.RUNNING,
                )
                if (s.tgProxyEnabled) {
                    TgProxyService.start(this)
                    CoreController.log("[base] Telegram-сервис: сервис запущен")
                }
                CoreController.updatePipeline(
                    carrier = PipelineStepState.OK,
                    auth = PipelineStepState.OK,
                )
                openBaseTun(cfg)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                CoreController.log("[base] ошибка запуска: $message")
                if (!stopping && !userStopped) {
                    BaseEngine.stop()
                    fatal("Base: $message")
                }
            }
        }
    }

    private fun resolveBaseStrategy(id: String): BaseStrategy? {
        if (id.startsWith("cmd:")) {
            val cmd = id.removePrefix("cmd:").trim()
            return cmd.takeIf { it.isNotBlank() }?.let { BaseStrategies.custom(it) }
        }
        return BaseStrategies.byId(this, id)
            ?: BaseStrategies.candidates(this).firstOrNull()
    }

    private fun probeStrategy(strategy: BaseStrategy, probeHost: String): Boolean {
        val host = probeHost.ifBlank { "www.google.com" }
        val t0 = System.currentTimeMillis()
        if (BaseEngine.start(this, strategy, strategy.sni.ifBlank { host }) != 0) {
            CoreController.log("[base] проба FAIL · ${strategy.label} · старт движка не удался")
            return false
        }
        val socks = BaseEngine.waitSocks(3000)
        val download = if (socks) BaseProbe.download(host, timeoutMs = 4500) else null
        val pq = if (download?.ok == true) BaseProbe.pqTls(host, timeoutMs = 4500) else null
        BaseEngine.stop()
        val ms = System.currentTimeMillis() - t0
        val ok = download?.ok == true
        val detail = when {
            !socks -> "SOCKS не ответил"
            download == null -> "проба не выполнена"
            download.ok -> "${download.bytes} Б · PQ " +
                if (pq?.ok == true) "OK" else BaseDiagnostics.errorLabel(pq?.errorKind.orEmpty())
            else -> "${BaseDiagnostics.errorLabel(download.errorKind)} · ${download.bytes} Б"
        }
        CoreController.log("[base] проба ${if (ok) "OK" else "FAIL"} · ${strategy.label} · $detail · $ms мс")
        BaseMlAnalyzer.recordResult(
            this,
            strategy,
            dev.framecraft.app.base.BaseProbeResult(
                id = strategy.id,
                phase = 0,
                ok = ok,
                ms = ms,
                downloadedBytes = download?.bytes ?: 0L,
                pqOk = pq?.ok == true,
                errorKind = download?.errorKind ?: "",
            ),
        )
        return ok
    }

    private fun openBaseTun(cfg: dev.framecraft.app.data.AppConfig) {
        if (tun != null || stopping) return
        val builder = Builder()
            .setSession("FrameCraft Base")
            .setMtu(BASE_MTU)
            .addAddress("198.18.0.1", 32)
            .addDnsServer("198.18.0.2")
        runCatching {
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
        applyRouting(builder, routing)
        applyRoutingPackages(builder, routing)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("TUN: establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
        if (stopping) return
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(BaseEngine.PORT, BASE_MTU),
                fd.fd,
            )
        }.getOrElse {
            fatal("hev не запустился: ${it.message}")
            return
        }
        if (rc != 0) {
            fatal("hev вернул код $rc")
            return
        }
        hevOn = true
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = BASE_MTU)
        updateNotification("Base подключён")
        CoreController.log("[base] TUN готов · стратегия активна")
        startTorStats()
        startBaseWatchdog()
        if (cfg.settings.probeEnabled && cfg.settings.autoProbeAfterConnect) {
            ProbeRunner.runTor(dev.framecraft.app.base.BaseEngine.PORT)
        }
    }

    private fun startBaseWatchdog() {
        watchdog?.interrupt()
        watchdog = thread(name = "framecraft-base-watch", isDaemon = true) {
            var lastSocksOk = System.currentTimeMillis()
            var lastProbe = System.currentTimeMillis()
            var failStreak = 0
            while (!stopping && hevOn) {
                if (!sleepQuietly(8000)) return@thread
                if (stopping || !hevOn) break
                val now = System.currentTimeMillis()
                val socksOk = BaseEngine.isRunning() && BaseEngine.waitSocks(800)
                if (!socksOk) {
                    if (now - lastSocksOk > 25_000) {
                        CoreController.log("[base] SOCKS не отвечает — переподключение")
                        reconnectBase("Base SOCKS не отвечает")
                        break
                    }
                    continue
                }
                lastSocksOk = now
                if (now - lastProbe < 30_000) continue
                lastProbe = now
                val s = appSettings ?: FrameCraftStore(this).load().settings
                val host = s.baseProbeHost.ifBlank { "www.google.com" }
                val download = BaseProbe.download(host, timeoutMs = 4500)
                if (download.ok) {
                    failStreak = 0
                    continue
                }
                failStreak++
                val why = BaseDiagnostics.errorLabel(download.errorKind)
                CoreController.log("[base] health FAIL · $why · ${download.bytes} Б · $failStreak/2")
                if (failStreak < 2) continue
                failStreak = 0
                if (s.baseAuto) {
                    if (!rotateBaseStrategy("$host: $why")) {
                        reconnectBase("Base: ротация не удалась ($why)")
                        break
                    }
                    lastProbe = System.currentTimeMillis()
                    lastSocksOk = System.currentTimeMillis()
                } else {
                    reconnectBase("Base: $why")
                    break
                }
            }
        }
    }

    private fun rotateBaseStrategy(reason: String): Boolean {
        if (stopping || baseRotating) return false
        baseRotating = true
        try {
            val s = appSettings ?: FrameCraftStore(this).load().settings
            val wifi = BaseSmartPicker.isWifi(this)
            val host = s.baseProbeHost.ifBlank { "www.google.com" }
            val stored = BaseSmartPicker.storedId(s, wifi)
            val currentId = baseActiveId.ifBlank { resolveBaseStrategy(stored)?.id.orEmpty() }
            val alternatives = BaseStrategies.candidates(this)
                .filter { it.id != currentId }
                .take(5)
            CoreController.log("[base] ротация: $reason · кандидатов ${alternatives.size}")
            BaseEngine.stop()
            var chosen: BaseStrategy? = null
            for (alt in alternatives) {
                if (stopping) return false
                if (BaseEngine.start(this, alt, alt.sni.ifBlank { host }) != 0) continue
                if (!BaseEngine.waitSocks(2500)) {
                    BaseEngine.stop()
                    continue
                }
                val download = BaseProbe.download(host, timeoutMs = 4000)
                if (download.ok) {
                    val pq = BaseProbe.pqTls(host, timeoutMs = 4000)
                    val pqLabel = if (pq.ok) "OK" else BaseDiagnostics.errorLabel(pq.errorKind)
                    CoreController.log("[base] ротация выбрала ${alt.label} · ${download.bytes} Б · PQ $pqLabel")
                    chosen = alt
                    break
                }
                CoreController.log("[base] ротация пропуск ${alt.label} · ${BaseDiagnostics.errorLabel(download.errorKind)}")
                BaseEngine.stop()
            }
            if (chosen == null) {
                BaseEngine.stop()
                return false
            }
            baseActiveId = chosen.id
            FrameCraftStore(this).updateSettings { st ->
                BaseSmartPicker.withStrategy(st, wifi, chosen.id)
            }
            return true
        } finally {
            baseRotating = false
        }
    }

    private fun reconnectBase(reason: String) {
        if (stopping || userStopped || reconnecting) return
        reconnecting = true
        CoreController.log("[base] переподключение: $reason")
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
            .addDnsServer("198.18.0.2")
        runCatching {
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
        applyRouting(builder, routing)
        applyRoutingPackages(builder, routing)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("TUN: establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        hevOn = false
        if (!dev.framecraft.app.tor.HevTunnel.available) {
            fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { "библиотека не загружена" }}")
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
            fatal("hev не запустился: ${it.message}")
            return
        }
        if (rc != 0) {
            fatal("hev вернул код $rc")
            return
        }
        hevOn = true
        CoreController.updatePipeline(
            provider = PipelineStepState.OK,
            carrier = PipelineStepState.OK,
            auth = PipelineStepState.OK,
        )
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = TOR_MTU)
        updateNotification("Tor подключён")
        CoreController.log("[tor] TUN готов · SOCKS5 127.0.0.1:${dev.framecraft.app.tor.TorEngine.socksPort}")
        startTorWatchdog()
        startTorStats()
        if (cfg.settings.probeEnabled && cfg.settings.autoProbeAfterConnect) {
            ProbeRunner.runTor(dev.framecraft.app.tor.TorEngine.socksPort)
        }
    }

    private fun startTots(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
        thread(name = "framecraft-tots", isDaemon = true) {
            CoreController.markConnecting(p.name.ifBlank { "ToTS" }, "tots", "tots")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (stopping) return@thread
            val baseDir = java.io.File(noBackupFilesDir, "tots")
            val launch = runCatching { TotsRunner.launchConfig(p, baseDir) }.getOrElse { error ->
                fatal("ToTS: ${error.message ?: "неверная конфигурация"}")
                return@thread
            }
            val builder = Builder()
                .setSession("FrameCraft ToTS")
                .setMtu(launch.mtu)
                .addAddress(launch.virtualIp, 32)
            applyRouting(builder, cfg.settings.routing)
            val dns = p.dns.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
            dns.forEach { runCatching { builder.addDnsServer(it) } }
            applyRoutingPackages(builder, cfg.settings.routing)
            val fd = runCatching { builder.establish() }.getOrElse { error ->
                fatal("TUN: establish(): ${error.message ?: error.javaClass.simpleName}")
                return@thread
            } ?: run {
                fatal("TUN: establish() вернул null")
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
                fatal("ToTS: ${error.message ?: "ядро не запустилось"}")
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
            updateNotification("ToTS подключён · ${launch.virtualIp}")
            CoreController.log("[tots] подключено · IP ${launch.virtualIp}, MTU ${launch.mtu}")
            thread(name = "framecraft-tots-watch", isDaemon = true) {
                while (!stopping && TotsRunner.isRunning() && tun === fd) {
                    if (!sleepQuietly(1000)) return@thread
                }
                if (!stopping) {
                    val reason = TotsRunner.currentError().ifBlank { "ядро ToTS остановилось" }
                    TotsRunner.stop()
                    fatal(reason)
                }
            }
        }
    }

    private fun startNativeCarrier(p: Profile, cfg: dev.framecraft.app.data.AppConfig) {
        thread(name = "framecraft-carrier", isDaemon = true) {
            CoreController.markConnecting(p.name.ifBlank { p.protocol }, p.protocol, "")
            CoreController.beginPipeline(cfg.settings.connectionPipelineEnabled, provider = PipelineStepState.RUNNING)
            Telemetry.reset()
            if (stopping) return@thread
            dev.framecraft.app.tor.HevTunnel.ensure(this)
            if (!dev.framecraft.app.tor.HevTunnel.available) {
                fatal("hev-tunnel: ${dev.framecraft.app.tor.HevTunnel.loadError.ifBlank { "библиотека не загружена" }}")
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
                fatal("${p.protocol}: ${e.message ?: "не удалось запустить carrier"}")
                return@thread
            }
            val socksPort = res.getOrNull() ?: return@thread
            openNativeTun(p, cfg, socksPort)
            if (stopping) return@thread
            thread(name = "framecraft-carrier-watch", isDaemon = true) {
                while (!stopping && CarrierManager.isRunning() && hevOn) {
                    if (!sleepQuietly(3000)) return@thread
                }
                if (!stopping) {
                    val err = CarrierManager.state.value.error.ifBlank { "carrier ${p.protocol} остановился" }
                    CarrierManager.markDead(err)
                    fatal(err)
                }
            }
        }
    }

    private fun openNativeTun(p: Profile, cfg: dev.framecraft.app.data.AppConfig, socksPort: Int) {
        if (tun != null || stopping) return
        val mtu = p.mtu.takeIf { it in 1280..1500 } ?: 1280
        val builder = Builder()
            .setSession("FrameCraft ${p.protocol}")
            .setMtu(mtu)
            .addAddress("198.18.0.1", 32)
            .addDnsServer("198.18.0.2")
        runCatching {
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        val routing = appSettings?.routing ?: dev.framecraft.app.data.SplitTunnel()
        applyRouting(builder, routing)
        applyRoutingPackages(builder, routing)
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            CarrierManager.stop()
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            CarrierManager.stop()
            fatal("TUN: establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        hevOn = false
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
        if (stopping) return
        val creds = CarrierManager.currentCredentials()
        val rc = runCatching {
            dev.framecraft.app.tor.HevTunnel.nativeStart(
                dev.framecraft.app.tor.HevTunnel.config(socksPort, mtu, creds?.username.orEmpty(), creds?.password.orEmpty()),
                fd.fd,
            )
        }.getOrElse {
            CarrierManager.stop()
            fatal("hev не запустился: ${it.message}")
            return
        }
        if (rc != 0) {
            CarrierManager.stop()
            fatal("hev вернул код $rc")
            return
        }
        hevOn = true
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = mtu)
        CoreController.log("[carrier] ${p.protocol}: hev-socks5-tunnel запущен на SOCKS 127.0.0.1:$socksPort")
        updateNotification("${p.protocol} подключён")
        CoreController.log("[carrier] ${p.protocol}: TUN готов · MTU $mtu")
        startTorStats()
        if (cfg.settings.probeEnabled && cfg.settings.autoProbeAfterConnect) {
            ProbeRunner.runTor(socksPort, creds?.username.orEmpty(), creds?.password.orEmpty())
        }
    }

    private fun startTorStats() {
        thread(name = "framecraft-tor-stats", isDaemon = true) {
            while (!stopping && hevOn) {
                if (!sleepQuietly(4000)) return@thread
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
                if (!sleepQuietly(15_000)) return@thread
                if (stopping || !hevOn) break
                if (!dev.framecraft.app.tor.HevTunnel.available) break
                val alive = runCatching { dev.framecraft.app.tor.HevTunnel.nativeIsRunning() }
                    .getOrElse { e ->
                        CoreController.log("[ERR] hev nativeIsRunning: ${e.message ?: e.javaClass.simpleName}")
                        false
                    }
                if (!alive) {
                    reconnectTor("туннель остановлен")
                    break
                }
                if (networkDown) continue
                val now = System.currentTimeMillis()
                if (now - lastProbe > 45_000) {
                    lastProbe = now
                    if (dev.framecraft.app.tor.TorEngine.probe(8000) != null) {
                        reconnectTor("Tor не отвечает")
                        break
                    }
                }
            }
        }
    }

    private fun reconnectTor(reason: String) {
        if (stopping || reconnecting) return
        reconnecting = true
        CoreController.log("[tor] переподключение: $reason")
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
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(request, cb) }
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
        val best = physicalNetwork()
        if (best == null) {
            if (defaultNetwork != null) {
                defaultNetwork = null
                lastNetKey = ""
                runCatching { setUnderlyingNetworks(null) }
            }
            if (!networkDown) {
                networkDown = true
                CoreController.log("[net] сеть пропала — жду восстановления")
                runCatching { TgProxy.onNetworkChanged() }
            }
            return
        }
        val key = transportKey(best)
        val wasDown = networkDown
        val prev = lastNetKey
        defaultNetwork = best
        lastNetKey = key
        runCatching { setUnderlyingNetworks(arrayOf(best)) }
        networkDown = false
        if (prev.isNotEmpty() && prev == key && !wasDown) return
        if (prev.isEmpty() && !wasDown) return
        val reason = when {
            prev.isEmpty() || wasDown -> "сеть вернулась"
            prev.substringAfter(':') != key.substringAfter(':') -> "смена сети Wi-Fi/мобильная"
            else -> "сеть изменилась"
        }
        CoreController.log("[net] $reason")
        runCatching { TgProxy.onNetworkChanged() }
        scheduleNetworkSettle(reason)
    }

    private fun scheduleNetworkSettle(reason: String) {
        val gen = ++netGen
        thread(name = "framecraft-net-settle", isDaemon = true) {
            if (!sleepQuietly(1500)) return@thread
            if (stopping || userStopped || gen != netGen) return@thread
            runCatching { handleNetworkSettle(reason) }
        }
    }

    private fun handleNetworkSettle(reason: String) {
        val s = appSettings ?: FrameCraftStore(this).load().settings
        val torMode = s.netMode == "tor" || torProfile?.carrier == "tor"
        if (torMode) {
            if (hevOn) {
                if (dev.framecraft.app.tor.TorEngine.probe() != null) reconnectTor("сеть: $reason")
            } else if (!reconnecting && reconnectThread?.isAlive != true) {
                scheduleReconnect("сеть: $reason", fast = true)
            }
            return
        }
        if (s.netMode == "base") {
            if (hevOn || BaseEngine.isRunning()) reconnectBase("сеть: $reason")
            return
        }
        if (CoreController.isRunning()) scheduleReconnect("сеть: $reason", fast = true)
    }

    private fun applyRouting(builder: Builder, split: dev.framecraft.app.data.SplitTunnel) {
        val resolved = runCatching { DomainRouteResolver.resolve(this, split.domains) }.getOrDefault(emptyList())
        val all = BypassRoutes.parseCidrs(split.cidrs + resolved)
        val v4 = all.filter { it.family == 4 }
        val v6 = all.filter { it.family == 6 }
        if (Build.VERSION.SDK_INT >= 33) {
            builder.addRoute("0.0.0.0", 0)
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
        }
        if (split.domains.isNotEmpty()) {
            CoreController.log("[routing] домены: ${split.domains.size} · IP: ${resolved.size}")
        }
        if (split.cidrs.isNotEmpty()) {
            CoreController.log("[routing] CIDR: ${split.cidrs.size} · IPv4 ${v4.size} · IPv6 ${v6.size}")
        }
    }

    private fun applyRoutingPackages(builder: Builder, split: dev.framecraft.app.data.SplitTunnel) {
        when (split.mode) {
            "include" -> {
                val targets = split.packages.filter { it != packageName }.distinct()
                if (targets.isEmpty()) {
                    disallowAllApps(builder)
                } else {
                    targets.forEach { pkg ->
                        runCatching { builder.addAllowedApplication(pkg) }
                            .onFailure { CoreController.log("[routing] приложение не найдено: $pkg") }
                    }
                }
            }
            "exclude" -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                split.packages.filter { it != packageName }.distinct().forEach { pkg ->
                    runCatching { builder.addDisallowedApplication(pkg) }
                }
            }
            else -> runCatching { builder.addDisallowedApplication(packageName) }
        }
    }

    private fun disallowAllApps(builder: Builder) {
        runCatching { builder.addDisallowedApplication(packageName) }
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

        applyRouting(builder, split)

        if (blockIPv6) {
            runCatching {
                builder.addAddress("fd00:77::2", 128)
                builder.addRoute("::", 0)
            }
        }

        val dnsList = dns.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("1.1.1.1", "1.0.0.1") }
        dnsList.forEach { runCatching { builder.addDnsServer(it) } }

        applyRoutingPackages(builder, split)

        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("TUN: establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        bridge = TunBridge(fd, 9000).also { it.start() }
        CoreController.setTunReady(ip)
        updateNotification("Подключено · $ip")
    }

    private fun openWgTun(p: Profile, b64: String) {
        if (tun != null || stopping) return
        val ini = runCatching {
            String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
        }.getOrElse {
            fatal("WGCONF не декодируется")
            return
        }
        val wg = WgConfig.parse(ini)
        if (wg.address.isBlank()) {
            fatal("WGCONF без адреса")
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
        if (hasV6) {
            builder.addRoute("::", 0)
        } else if (blockIPv6) {
            runCatching {
                builder.addAddress("fd00:77::2", 128)
                builder.addRoute("::", 0)
            }
        }
        builder.addRoute("0.0.0.0", 0)
        val dnsList = wg.dns.ifEmpty { p.dns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") } }
        dnsList.forEach { runCatching { builder.addDnsServer(it) } }
        runCatching { builder.addDisallowedApplication(packageName) }

        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("TUN: establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        if (!CoreController.serveTunFd(CoreController.tunSockPath(this), fd)) {
            fatal("TUN-fd не дошёл до ядра")
            return
        }
        CoreController.setTunReady(wg.address)
        CoreController.log("[OK] WireGuard поднят · ${wg.address}")
        updateNotification("Подключено · ${wg.address}")
    }

    private fun stopTunnel(preserveError: Boolean) {
        stopping = true
        closeBlocker()
        releaseLocks()
        watchdog?.interrupt()
        watchdog = null
        if (hevOn) {
            hevOn = false
            runCatching { dev.framecraft.app.tor.HevTunnel.nativeStop() }
        }
        BaseEngine.stop()
        baseActiveId = ""
        bridge?.stop()
        bridge = null
        CoreController.onWgConf = null
        runCatching { dev.framecraft.app.tor.TorRouter.stop() }
        runCatching { dev.framecraft.app.tor.TorEngine.hardStop(this) }
        runCatching { CarrierManager.stop() }
        totsSession = null
        runCatching { TotsRunner.stop() }
        runCatching { tun?.close() }
        tun = null
        ProbeRunner.reset()
        CoreController.stop(preserveError = preserveError)
    }

    override fun onRevoke() {
        blocking = false
        closeBlocker()
        stopTunnel(preserveError = false)
        stopSelf()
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
        CoreController.log("[killswitch] интернет приостановлен без соединения")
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
            .setContentText("Доступ приостановлен: соединение выключено")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Возобновить доступ", unlock).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        netCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        netCallback = null
        idleReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
        idleReceiver = null
        blocking = false
        closeBlocker()
        stopTunnel(preserveError = CoreController.state.value.error.isNotBlank())
        super.onDestroy()
    }

    private fun fatal(msg: String) {
        CoreController.failPipeline()
        CoreController.log("FATAL: $msg")
        updateNotification("Ошибка: $msg")
        if (userStopped || appSettings?.keepConnected != true) {
            stopTunnel(preserveError = true)
            if (appSettings?.killSwitch == true && startBlocker()) return
            stopSelf()
            return
        }
        stopTunnel(preserveError = true)
        scheduleReconnect(msg)
    }

    private fun scheduleReconnect(reason: String, fast: Boolean = false) {
        if (userStopped) return
        if (reconnectThread?.isAlive == true) {
            if (!fast) return
            reconnectThread?.interrupt()
            reconnectThread = null
        }
        val maxMs = (appSettings?.reconnectMaxBackoffSeconds ?: 60) * 1000L
        var delay: Long
        if (fast) {
            reconnectAttempt = 0
            delay = 500L
        } else {
            val shift = reconnectAttempt.coerceAtMost(6)
            delay = (1000L shl shift).coerceAtMost(maxMs)
            delay = (delay * (0.8 + Math.random() * 0.4)).toLong().coerceIn(500L, maxMs)
            reconnectAttempt++
        }
        reconnectThread = thread(name = "framecraft-reconnect", isDaemon = true) {
            updateNotification("Переподключение через ${delay / 1000} с")
            if (!sleepQuietly(delay)) return@thread
            if (userStopped) return@thread
            CoreController.log("[lifecycle] переподключение: $reason")
            stopping = false
            runCatching {
                ContextCompat.startForegroundService(
                    this@FrameCraftVpnService,
                    Intent(this@FrameCraftVpnService, FrameCraftVpnService::class.java).setAction(ACTION_START),
                )
            }
        }
    }

    private fun acquireLocks(s: AppSettings) {
        releaseLocks()
        if (s.wakeLockEnabled) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "framecraft:tunnel").apply {
                    setReferenceCounted(false)
                    acquire(10 * 60 * 1000L)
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
        lockRenew = thread(name = "framecraft-lock-renew", isDaemon = true) {
            while (!stopping && !userStopped) {
                if (!sleepQuietly(9 * 60 * 1000L)) return@thread
                if (wakeLock?.isHeld == true) runCatching { wakeLock?.acquire(10 * 60 * 1000L) }
            }
        }
    }

    private fun onTunUp() {
        reconnectAttempt = 0
        val n = defaultNetwork ?: physicalNetwork()
        if (n != null) {
            defaultNetwork = n
            lastNetKey = transportKey(n)
            runCatching { setUnderlyingNetworks(arrayOf(n)) }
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

    private fun registerIdleReceiver() {
        if (idleReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action
                if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_SCREEN_OFF) {
                    runCatching { TgProxy.onScreenState(action == Intent.ACTION_SCREEN_ON) }
                    return
                }
                if (stopping || userStopped) return
                if (!CoreController.isRunning() && !hevOn) return
                val pm = getSystemService(PowerManager::class.java)
                if (pm?.isDeviceIdleMode == false) {
                    if (!CoreController.isRunning()) scheduleReconnect("выход из Doze")
                    else CoreController.feedLine("PROBE")
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        idleReceiver = receiver
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (userStopped || appSettings?.keepConnected != true) {
            stopTunnel(preserveError = false)
            stopSelf()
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
            val ch = NotificationChannel(CHANNEL, "FrameCraft", NotificationManager.IMPORTANCE_LOW)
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
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Стоп", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, notification(text))
    }

    companion object {
        const val ACTION_START = "dev.framecraft.app.START"
        const val ACTION_STOP = "dev.framecraft.app.STOP"
        const val ACTION_UNBLOCK = "dev.framecraft.app.UNBLOCK"
        private const val TOR_MTU = 8500
        private const val BASE_MTU = 1500
        private const val DELAY_FD_LISTEN_MS = 5000L
        private const val CHANNEL = "framecraft_vpn"
        private const val NOTIF_ID = 42
    }
}
