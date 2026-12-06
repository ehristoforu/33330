package dev.unitt.app.tunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.unitt.app.MainActivity
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
import java.net.InetAddress
import kotlin.concurrent.thread

class UnittVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var bridge: TunBridge? = null
    @Volatile private var stopping = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel(preserveError = false)
            stopSelf()
            return START_NOT_STICKY
        }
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
        if (cfg.settings.netMode == "tor") {
            val p = Profile(
                name = "Tor",
                carrier = "tor",
                mode = "raw",
                torTransport = cfg.settings.torTransport,
                torBridges = cfg.settings.torBridges,
                torExit = cfg.settings.torExit,
            )
            startTor(p, cfg)
            return START_STICKY
        }
        val p = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
        if (p == null) {
            fatal("нет активного профиля")
            return START_NOT_STICKY
        }
        if (p.carrier == "tor") {
            startTor(p, cfg)
            return START_STICKY
        }
        CoreController.start(this, p, 9000) { ip, dns, mtu ->
            openTun(p, ip, dns, mtu, cfg.settings.blockIPv6)
        }
        if (p.mode == "wg" && (p.carrier == "turn" || p.carrier == "direct")) {
            CoreController.onWgConf = { b64 -> openWgTun(p, b64) }
        }
        thread(name = "unitt-core-watch", isDaemon = true) {
            while (!stopping && CoreController.isRunning()) Thread.sleep(400)
            if (!stopping) {
                val err = CoreController.state.value.error.ifBlank { "ядро остановилось" }
                fatal(err)
            }
        }
        return START_STICKY
    }

    private fun startTor(p: Profile, cfg: dev.unitt.app.data.AppConfig) {
        thread(name = "unitt-tor", isDaemon = true) {
            try {
                CoreController.markConnecting("Tor", "tor")
                CoreController.log("[tor] старт: ${p.torTransport.ifBlank { "snowflake" }}")
                dev.unitt.app.tor.TorEngine.start(this, p).getOrThrow()
                if (stopping) return@thread
                CoreController.start(this, p, 9000, resetLogs = false) { _, _, _ -> }
                openTorTun(p, cfg)
            } catch (e: Exception) {
                fatal("Tor: ${e.message}")
            }
        }
    }

    private fun openTorTun(p: Profile, cfg: dev.unitt.app.data.AppConfig) {
        if (tun != null || stopping) return
        // Схема как в Orbot: /24, отдельный маршрут для fake-DNS, IPv6 всегда,
        // метрика Wi-Fi не важна, TUN в блокирующем режиме.
        val builder = Builder()
            .setSession("Unitt Tor")
            .addAddress("192.168.50.1", 24)
            .addRoute("0.0.0.0", 0)
            .addRoute("10.0.0.1", 32)
            .addDnsServer("10.0.0.1")
        runCatching {
            builder.addAddress("fdfe:dcba:9876::1", 126)
            builder.addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                builder.setMetered(false)
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        // setBlocking появился в API 30 — на 28/29 вызов бросит NoSuchMethod.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { builder.setBlocking(true) }
        }
        runCatching { builder.addDisallowedApplication(packageName) }
        val fd = builder.establish() ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
        // Как в Orbot: даём маршрутам устояться, потом отдаём fd ядру.
        Thread.sleep(5000)
        if (stopping) return
        CoreController.serveTunFd(CoreController.tunSockPath(this), fd)
        CoreController.setTunReady("192.168.50.1")
        updateNotification("Tor подключён")
        selfCheckThroughTun()
    }

    /**
     * Проверка ровно того пути, которым ходят приложения: DNS к VPN-серверу и
     * TCP через TUN. Свой процесс исключён из VPN, поэтому сокет привязываем к
     * VPN-сети вручную. Результат — строкой в лог, чтобы не гадать.
     */
    private fun selfCheckThroughTun() {
        thread(name = "unitt-tun-check", isDaemon = true) {
            try {
                val cm = getSystemService(ConnectivityManager::class.java)
                var vpn: Network? = null
                for (i in 0 until 40) {
                    vpn = cm.allNetworks.firstOrNull {
                        cm.getNetworkCapabilities(it)
                            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                    }
                    if (vpn != null) break
                    Thread.sleep(500)
                }
                if (vpn == null) {
                    CoreController.log("[tun-check] VPN-сеть не найдена")
                    return@thread
                }
                val dnsText = if (Build.VERSION.SDK_INT >= 30) {
                    val ip = runCatching { vpn.getByName("example.com")?.hostAddress }.getOrNull()
                    when {
                        ip == null -> "нет"
                        // 198.18.0.0/15 — пул фейковых адресов ядра (mapdns):
                        // значит приложение реально идёт в наш DNS.
                        ip.startsWith("198.18.") || ip.startsWith("198.19.") -> "$ip (fake, ok)"
                        else -> "$ip (не наш DNS)"
                    }
                } else {
                    "api<30"
                }
                val answer = runCatching {
                    // bindSocket из «исключённого из VPN» процесса даёт EPERM —
                    // штатный путь это сокет-фабрика самой VPN-сети.
                    val s = vpn.socketFactory.createSocket("1.1.1.1", 80)
                    s.soTimeout = 15000
                    s.getOutputStream().write(
                        "HEAD / HTTP/1.0\r\nHost: one.one.one.one\r\n\r\n".toByteArray(),
                    )
                    val line = s.getInputStream().bufferedReader().readLine() ?: "пусто"
                    s.close()
                    line
                }.getOrElse { "сбой: ${it.message}" }
                CoreController.log("[tun-check] DNS=$dnsText TCP=$answer")
            } catch (e: Exception) {
                CoreController.log("[tun-check] сбой: ${e.message}")
            }
        }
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

        val fd = builder.establish() ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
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
            .addAddress(wg.address.substringBefore("/"), wg.address.substringAfter("/", "32").toIntOrNull() ?: 32)

        if (blockIPv6) {
            runCatching {
                builder.addAddress("fd00:77::2", 128)
                builder.addRoute("::", 0)
            }
        }
        builder.addRoute("0.0.0.0", 0)
        val dnsList = wg.dns.ifEmpty { p.dns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") } }
        dnsList.forEach { runCatching { builder.addDnsServer(it) } }
        runCatching { builder.addDisallowedApplication(packageName) }

        val fd = builder.establish() ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
        // Ядро уже ждёт fd на сокете (печатает WGCONF прямо перед dial).
        CoreController.serveTunFd(CoreController.tunSockPath(this), fd)
        CoreController.setTunReady(wg.address)
        CoreController.log("[OK] WireGuard поднят · ${wg.address}")
        updateNotification("Подключено · ${wg.address}")
    }

    private fun stopTunnel(preserveError: Boolean) {
        stopping = true
        bridge?.stop()
        bridge = null
        CoreController.onWgConf = null
        runCatching { dev.unitt.app.tor.TorEngine.stop(this) }
        runCatching { tun?.close() }
        tun = null
        CoreController.stop(preserveError = preserveError)
    }

    override fun onRevoke() {
        stopTunnel(preserveError = false)
        stopSelf()
    }

    override fun onDestroy() {
        stopTunnel(preserveError = CoreController.state.value.error.isNotBlank())
        super.onDestroy()
    }

    private fun fatal(msg: String) {
        CoreController.log("FATAL: $msg")
        updateNotification("Ошибка: $msg")
        stopTunnel(preserveError = true)
        stopSelf()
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
        private const val CHANNEL = "unitt_vpn"
        private const val NOTIF_ID = 42
    }
}
