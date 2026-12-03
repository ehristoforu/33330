package dev.unitt.app.tunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.unitt.app.MainActivity
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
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
            stopTunnel()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, notification("Подключение…"))
        stopping = false
        val cfg = UnittStore(this).load()
        val p = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
        if (p == null) {
            fatal("нет активного профиля")
            return START_NOT_STICKY
        }
        CoreController.start(this, p, 9000) { ip, dns, mtu ->
            openTun(p, ip, dns, mtu)
        }
        thread(name = "unitt-core-watch", isDaemon = true) {
            while (!stopping && CoreController.isRunning()) Thread.sleep(500)
            if (!stopping) {
                val err = CoreController.state.value.error.ifBlank { "ядро остановилось" }
                fatal(err)
            }
        }
        return START_STICKY
    }

    private fun openTun(p: Profile, ip: String, dns: String, mtu: Int) {
        if (tun != null) return
        val builder = VpnService.Builder()
            .setSession("Unitt")
            .setMtu(mtu.coerceIn(576, 1500))
            .addAddress(ip, 32)
            .addRoute("0.0.0.0", 0)
        dns.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
            runCatching { builder.addDnsServer(it) }
        }
        // Never route our own transport through the tunnel.
        runCatching { builder.addDisallowedApplication(packageName) }
        when (p.split.mode) {
            "include" -> p.split.packages.forEach { runCatching { builder.addAllowedApplication(it) } }
            "exclude" -> p.split.packages.forEach { runCatching { builder.addDisallowedApplication(it) } }
        }
        val fd = builder.establish() ?: run {
            fatal("VpnService.establish() вернул null")
            return
        }
        tun = fd
        bridge = TunBridge(fd, 9000).also { it.start() }
        updateNotification("Подключено · $ip")
    }

    private fun stopTunnel() {
        stopping = true
        bridge?.stop()
        bridge = null
        runCatching { tun?.close() }
        tun = null
        CoreController.stop()
    }

    override fun onRevoke() {
        stopTunnel()
        stopSelf()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    private fun fatal(msg: String) {
        CoreController.log("FATAL: $msg")
        updateNotification("Ошибка: $msg")
        stopTunnel()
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
