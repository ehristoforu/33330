package dev.unitt.app.tunnel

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
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.unitt.app.MainActivity
import dev.unitt.app.data.AppSettings
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
import dev.unitt.app.data.isVpnProfile
import java.net.InetAddress
import kotlin.concurrent.thread

class UnittVpnService : VpnService() {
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
            val s = appSettings ?: UnittStore(this).load().settings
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

        val cfg = UnittStore(this).load()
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
        val vpnProfiles = dev.unitt.app.data.profilesForMode(cfg.profiles, cfg.settings.netMode)
        val p = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
        if (p == null) {
            fatal(if (cfg.settings.netMode == "warp") "нет WARP-профиля" else "нет активного профиля")
            return START_NOT_STICKY
        }
        if (p.carrier == "tor") {
            startTor(p, cfg)
            return START_STICKY
        }
        CoreController.start(this, p, 9000) { ip, dns, mtu ->
            openTun(p, ip, dns, mtu, cfg.settings.blockIPv6)
        }
        if ((p.mode == "wg" || p.mode == "warp") && (p.carrier == "turn" || p.carrier == "direct")) {
            CoreController.onWgConf = { b64 -> openWgTun(p, b64) }
        }
        thread(name = "unitt-core-watch", isDaemon = true) {
            while (!stopping && CoreController.isRunning()) { if (!sleepQuietly(400)) return@thread }
            if (!stopping) {
                val err = CoreController.state.value.error.ifBlank { "ядро остановилось" }
                fatal(err)
            }
        }
        return START_STICKY
    }

    private fun torProfileFor(cfg: dev.unitt.app.data.AppConfig): Profile? {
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
            val vpn = dev.unitt.app.data.profilesForMode(cfg.profiles, cfg.settings.netMode)
            vpn.firstOrNull { it.id == cfg.activeId } ?: vpn.firstOrNull()
        }
    }

    private fun startTor(p: Profile, cfg: dev.unitt.app.data.AppConfig) {
        torProfile = p
        thread(name = "unitt-tor", isDaemon = true) {
            CoreController.markConnecting("Tor", "tor")
            Telemetry.reset()
            if (stopping) return@thread
            val res = dev.unitt.app.tor.TorRouter.connect(this, cfg, p) {
                if (stopping) throw dev.unitt.app.tor.TorRouter.Cancelled()
                openTorTun(p, cfg)
            }
            res.onFailure { e ->
                if (e !is dev.unitt.app.tor.TorRouter.Cancelled && !stopping) {
                    fatal("Tor: ${e.message}")
                }
            }
        }
    }

    private fun openTorTun(p: Profile, cfg: dev.unitt.app.data.AppConfig) {
        if (tun != null || stopping) return
        // Схема как в Orbot: /24, отдельный маршрут для fake-DNS, IPv6 всегда,
        // метрика Wi-Fi не важна, TUN в блокирующем режиме.
        val builder = Builder()
            .setSession("Unitt Tor")
            .setMtu(TOR_MTU)
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)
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
        runCatching { builder.addDisallowedApplication(packageName) }
        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("VpnService.establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        hevOn = false
        if (!dev.unitt.app.tor.HevTunnel.available) {
            fatal("libhev-tunnel-jni.so не собрана")
            return
        }
        // Как в Orbot: даём маршрутам устояться, потом поднимаем hev на этом fd.
        if (!sleepQuietly(DELAY_FD_LISTEN_MS)) return
        if (stopping) return
        val rc = runCatching {
            dev.unitt.app.tor.HevTunnel.nativeStart(
                dev.unitt.app.tor.HevTunnel.config(dev.unitt.app.tor.TorEngine.socksPort, TOR_MTU),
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
        CoreController.setTunReady("198.18.0.1", dns = "198.18.0.2", mtu = TOR_MTU)
        updateNotification("Tor подключён")
        startTorWatchdog()
        startTorStats()
        if (cfg.settings.probeEnabled && cfg.settings.autoProbeAfterConnect) {
            ProbeRunner.runTor(dev.unitt.app.tor.TorEngine.socksPort)
        }
    }

    private fun startTorStats() {
        thread(name = "unitt-tor-stats", isDaemon = true) {
            while (!stopping && hevOn) {
                if (!sleepQuietly(2000)) return@thread
                val stats = runCatching { dev.unitt.app.tor.HevTunnel.nativeGetStats() }.getOrNull()
                    ?: continue
                if (stats.size >= 4) Telemetry.onTorBytes(stats[1], stats[3])
            }
        }
    }

    private fun startTorWatchdog() {
        watchdog?.interrupt()
        watchdog = thread(name = "unitt-tor-watch", isDaemon = true) {
            var lastProbe = 0L
            while (!stopping && hevOn) {
                if (!sleepQuietly(10_000)) return@thread
                if (stopping || !hevOn) break
                if (!dev.unitt.app.tor.HevTunnel.available) break
                val alive = runCatching { dev.unitt.app.tor.HevTunnel.nativeIsRunning() }
                    .getOrElse { e ->
                        CoreController.log("[ERR] hev nativeIsRunning: ${e.message ?: e.javaClass.simpleName}")
                        false
                    }
                if (!alive) {
                    reconnectTor("туннель остановлен")
                    break
                }
                val now = System.currentTimeMillis()
                if (now - lastProbe > 30_000) {
                    lastProbe = now
                    if (networkDown && dev.unitt.app.tor.TorEngine.probe() != null) {
                        reconnectTor("SOCKS не отвечает")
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
        runCatching { dev.unitt.app.tor.HevTunnel.nativeStop() }
        runCatching { dev.unitt.app.tor.TorRouter.stop() }
        runCatching { dev.unitt.app.tor.TorEngine.hardStop(this) }
        runCatching { tun?.close() }
        tun = null
        thread(name = "unitt-tor-reconnect", isDaemon = true) {
            try {
                val cfg = UnittStore(this).load()
                val p = torProfileFor(cfg) ?: torProfile ?: return@thread
                torProfile = p
                CoreController.markConnecting("Tor", "tor")
                val res = dev.unitt.app.tor.TorRouter.connect(this, cfg, p) {
                    if (stopping) throw dev.unitt.app.tor.TorRouter.Cancelled()
                    openTorTun(p, cfg)
                }
                res.onFailure { e ->
                    if (e !is dev.unitt.app.tor.TorRouter.Cancelled && !stopping) fatal("Tor: ${e.message}")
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
            override fun onLost(network: Network) {
                if (stopping || isVpnNetwork(network)) return
                if (network != defaultNetwork) return
                val fallback = physicalNetwork()
                defaultNetwork = fallback
                runCatching { setUnderlyingNetworks(fallback?.let { arrayOf(it) }) }
                if (fallback != null) return
                if (!networkDown) CoreController.log("[net] сеть пропала — жду восстановления")
                networkDown = true
            }

            override fun onAvailable(network: Network) {
                if (stopping || isVpnNetwork(network)) return
                defaultNetwork = network
                runCatching { setUnderlyingNetworks(arrayOf(network)) }
                val wasDown = networkDown
                networkDown = false
                if (!wasDown) return
                thread(name = "unitt-net-restore", isDaemon = true) {
                    if (!sleepQuietly(4000)) return@thread
                    if (stopping) return@thread
                    if (hevOn) {
                        if (dev.unitt.app.tor.TorEngine.probe() != null) reconnectTor("сеть вернулась")
                    } else if (CoreController.isRunning()) {
                        scheduleReconnect("сеть вернулась")
                    }
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        netCallback = cb
    }

    private fun openTun(p: Profile, ip: String, dns: String, mtu: Int, blockIPv6: Boolean) {
        if (tun != null || stopping) return
        val builder = Builder()
            .setSession("Unitt")
            .setMtu(mtu.coerceIn(576, 1500))
            .addAddress(ip, 32)

        val cidrs = BypassRoutes.parseCidrs(p.split.cidrs)
        if (cidrs.isEmpty()) {
            builder.addRoute("0.0.0.0", 0)
        } else if (Build.VERSION.SDK_INT >= 33) {
            builder.addRoute("0.0.0.0", 0)
            cidrs.forEach { c ->
                runCatching {
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(c.toAddressString()), c.prefix))
                }
            }
        } else {
            val allowed = BypassRoutes.allowedRoutesExcluding(cidrs)
            allowed.forEach { c ->
                runCatching { builder.addRoute(c.toAddressString(), c.prefix) }
            }
        }

        if (blockIPv6) {
            // Trap IPv6 traffic into the TUN where the IPv4-only core drops it safely.
            runCatching {
                builder.addAddress("fd00:77::2", 128)
                builder.addRoute("::", 0)
            }
        }

        val dnsList = dns.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { p.dns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") } }
        dnsList.forEach { runCatching { builder.addDnsServer(it) } }

        // Android forbids mixing addAllowedApplication and addDisallowedApplication.
        when (p.split.mode) {
            "include" -> {
                val targets = p.split.packages.filter { it != packageName }
                if (targets.isEmpty()) {
                    runCatching { builder.addDisallowedApplication(packageName) }
                } else {
                    targets.forEach { runCatching { builder.addAllowedApplication(it) } }
                }
            }
            "exclude" -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                p.split.packages.filter { it != packageName }.forEach {
                    runCatching { builder.addDisallowedApplication(it) }
                }
            }
            else -> {
                runCatching { builder.addDisallowedApplication(packageName) }
            }
        }

        val fd = runCatching { builder.establish() }.getOrElse { e ->
            fatal("VpnService.establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("VpnService.establish() вернул null")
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
        val blockIPv6 = UnittStore(this).load().settings.blockIPv6
        val builder = Builder()
            .setSession("UnifiedTT")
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
            fatal("VpnService.establish(): ${e.message ?: e.javaClass.simpleName}")
            return
        } ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
        onTunUp()
        // Ядро уже ждёт fd на сокете (печатает WGCONF прямо перед dial).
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
            runCatching { dev.unitt.app.tor.HevTunnel.nativeStop() }
        }
        bridge?.stop()
        bridge = null
        CoreController.onWgConf = null
        runCatching { dev.unitt.app.tor.TorRouter.stop() }
        runCatching { dev.unitt.app.tor.TorEngine.stop(this) }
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

    /**
     * Kill switch: пустой VPN с маршрутом по умолчанию. Пакеты уходят в TUN,
     * который никто не читает, — интернета нет, пока пользователь не снимет
     * блокировку или не запустит туннель. По умолчанию выключено.
     */
    private fun startBlocker(): Boolean {
        if (VpnService.prepare(this) != null) return false
        closeBlocker()
        val builder = Builder()
            .setSession("Unitt kill switch")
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
        CoreController.log("[killswitch] интернет заблокирован без VPN")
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
            this, 2, Intent(this, UnittVpnService::class.java).setAction(ACTION_UNBLOCK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Unitt")
            .setContentText("Интернет заблокирован: VPN выключен (kill switch)")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Отключить блокировку", unlock).build())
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

    private fun scheduleReconnect(reason: String) {
        if (userStopped || reconnectThread?.isAlive == true) return
        val maxMs = (appSettings?.reconnectMaxBackoffSeconds ?: 60) * 1000L
        val shift = reconnectAttempt.coerceAtMost(6)
        var delay = (1000L shl shift).coerceAtMost(maxMs)
        delay = (delay * (0.8 + Math.random() * 0.4)).toLong().coerceIn(500L, maxMs)
        reconnectAttempt++
        reconnectThread = thread(name = "unitt-reconnect", isDaemon = true) {
            updateNotification("Переподключение через ${delay / 1000} с")
            if (!sleepQuietly(delay)) return@thread
            if (userStopped) return@thread
            CoreController.log("[lifecycle] переподключение: $reason")
            stopping = false
            runCatching {
                ContextCompat.startForegroundService(
                    this@UnittVpnService,
                    Intent(this@UnittVpnService, UnittVpnService::class.java).setAction(ACTION_START),
                )
            }
        }
    }

    private fun acquireLocks(s: AppSettings) {
        releaseLocks()
        if (s.wakeLockEnabled) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unitt:tunnel").apply {
                    setReferenceCounted(false)
                    acquire(10 * 60 * 1000L)
                }
            }
        }
        if (s.wifiLockEnabled) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "unitt:wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
        lockRenew = thread(name = "unitt-lock-renew", isDaemon = true) {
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
            runCatching { setUnderlyingNetworks(arrayOf(n)) }
        }
    }

    private fun isVpnNetwork(network: Network): Boolean = runCatching {
        getSystemService(ConnectivityManager::class.java)
            ?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    /** Физическая сеть (Wi-Fi/LTE), без самого VPN; activeNetwork может быть VPN. */
    private fun physicalNetwork(): Network? = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return null
        val active = cm.activeNetwork
        if (active != null && !isVpnNetwork(active)) return active
        cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !isVpnNetwork(n)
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

    /** Прерывание штатное при остановке: не даём InterruptedException уронить процесс. */
    private fun sleepQuietly(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (_: InterruptedException) {
        false
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Unitt", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun notification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, UnittVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Unitt")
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
        const val ACTION_START = "dev.unitt.app.START"
        const val ACTION_STOP = "dev.unitt.app.STOP"
        const val ACTION_UNBLOCK = "dev.unitt.app.UNBLOCK"
        // Как в Orbot/8vpn: hev-стек и tun2socks работают с большим MTU.
        private const val TOR_MTU = 8500
        private const val DELAY_FD_LISTEN_MS = 5000L
        private const val CHANNEL = "unitt_vpn"
        private const val NOTIF_ID = 42
    }
}
