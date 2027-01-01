package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.LocalServerSocket
import android.net.VpnService
import android.os.Build
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.R
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

internal fun FrameCraftVpnService.startBlocker(): Boolean {
    if (VpnService.prepare(this) != null) return false
    closeBlocker()
    val builder = VpnService.Builder()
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

internal fun FrameCraftVpnService.closeBlocker() {
    val fd = blockerTun ?: return
    blockerTun = null
    runCatching { fd.close() }
}

internal fun FrameCraftVpnService.blockerNotification(): Notification {
    val pi = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val unlock = PendingIntent.getService(
        this, 2, Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_UNBLOCK),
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

internal fun FrameCraftVpnService.startProtectServer() {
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

internal fun FrameCraftVpnService.fatal(msg: String) {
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

internal fun FrameCraftVpnService.failPermanently(msg: String) {
    CoreController.failPipeline()
    CoreController.log("FATAL: $msg")
    updateNotification(UiText.get(R.string.ui_oshibka_523167, msg))
    FrameCraftVpnService.setDesiredRunning(this, false)
    stopTunnel(preserveError = true)
    if (currentSettings().killSwitch && startBlocker()) return
    stopSelf()
}

internal fun FrameCraftVpnService.cancelReconnect() {
    val current = reconnectThread
    reconnectGen.incrementAndGet()
    if (current != null && current !== Thread.currentThread()) current.interrupt()
    reconnectThread = null
}

internal fun FrameCraftVpnService.scheduleReconnect(reason: String, fast: Boolean = false) {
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
                this,
                Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
        }
    }
}
