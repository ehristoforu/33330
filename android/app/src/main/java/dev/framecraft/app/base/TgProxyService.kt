package dev.framecraft.app.base

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.FrameCraftStore
import kotlin.concurrent.thread

class TgProxyService : Service() {
    @Volatile private var active = false
    @Volatile private var manualStop = false
    @Volatile private var screenOn = true
    @Volatile private var lastRestartAt = 0L
    @Volatile private var lastNetworkAt = 0L
    private var watchdog: Thread? = null
    private var keepAlive: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var screenReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TgProxyNotify.ensureChannel(this)
        registerNetwork()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_STOP -> {
                manualStop = true
                active = false
                TgProxy.stop()
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return Service.START_NOT_STICKY
            }
            ACTION_CHECK, ACTION_RESTART -> {
                manualStop = false
                promote()
                active = true
                val restart = action == ACTION_RESTART
                thread(name = "tg-proxy-ensure", isDaemon = true) {
                    if (restart) restartProxy("ручной перезапуск") else ensureProxy("проверка")
                }
            }
            else -> {
                manualStop = false
                promote()
                active = true
                thread(name = "tg-proxy-ensure", isDaemon = true) { ensureProxy("запуск") }
            }
        }
        startLoops()
        return Service.START_STICKY
    }

    private fun promote() {
        val notif = TgProxyNotify.build(this, "Telegram-сервис работает")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun ensureProxy(reason: String) {
        if (manualStop) return
        val cfg = runCatching { FrameCraftStore(this).load() }.getOrNull() ?: return
        val s = cfg.settings
        if (!s.tgProxyEnabled) {
            active = false
            TgProxy.stop()
            stopSelf()
            return
        }
        active = true
        if (!TgProxy.available) {
            TgProxyNotify.update(this, "Движок Telegram-сервиса недоступен")
            return
        }
        if (TgProxy.running && TgProxy.probePort()) {
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
            return
        }
        if (TgProxy.running) TgProxy.stop()
        val secret = TgProxy.ensureSecret(s) { value ->
            FrameCraftStore(this).updateSettings { it.copy(tgProxySecret = value) }
        }
        if (manualStop) return
        val rc = TgProxy.start(this, s, secret)
        if (rc == 0) {
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
        } else {
            val err = TgProxy.status.value.message.ifBlank { "код $rc" }
            TgProxyNotify.update(this, "Ошибка Telegram-сервиса: $err")
        }
    }

    private fun restartProxy(reason: String) {
        if (!active && manualStop) return
        lastRestartAt = System.currentTimeMillis()
        TgProxy.markRestart()
        TgProxy.stop()
        ensureProxy(reason)
    }

    private fun startLoops() {
        if (watchdog?.isAlive != true) {
            watchdog = thread(name = "tg-proxy-watchdog", isDaemon = true) {
                while (active) {
                    if (!sleepQuietly(SLEEP_CHECK_MS)) break
                    if (!active) break
                    val cfg = runCatching { FrameCraftStore(this).load() }.getOrNull() ?: continue
                    if (!cfg.settings.tgProxyEnabled) {
                        active = false
                        TgProxy.stop()
                        stopSelf()
                        break
                    }
                    if (!TgProxy.running || !TgProxy.probePort(timeoutMs = 1800)) {
                        restartProxy("плановое восстановление")
                    }
                }
            }
        }
        if (keepAlive?.isAlive != true) {
            keepAlive = thread(name = "tg-proxy-keepalive", isDaemon = true) {
                var failures = 0
                while (active) {
                    if (!sleepQuietly(keepAliveIntervalMs())) break
                    if (!active) break
                    if (!screenOn && !TgProxy.running) continue
                    if (TgProxy.running && TgProxy.probePort(timeoutMs = 1200)) {
                        failures = 0
                    } else {
                        failures++
                        if (failures >= 2) {
                            failures = 0
                            restartProxy("keep-alive")
                        } else {
                            TgProxy.onNetworkChanged()
                        }
                    }
                }
            }
        }
    }

    private fun keepAliveIntervalMs(): Long {
        val mobile = isMobileNetwork()
        return if (mobile) KEEPALIVE_MOBILE_MS else KEEPALIVE_WIFI_MS
    }

    private fun isMobileNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun registerNetwork() {
        if (netCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkEvent()
            override fun onLost(network: Network) = onNetworkEvent()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onNetworkEvent()
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        netCallback = cb
    }

    private fun onNetworkEvent() {
        val now = System.currentTimeMillis()
        if (now - lastNetworkAt < 2500L) return
        lastNetworkAt = now
        runCatching { TgProxy.onNetworkChanged() }
        verifyAsync("смена сети")
    }

    private fun verifyAsync(reason: String, timeoutMs: Int = 1500) {
        thread(name = "tg-proxy-verify", isDaemon = true) {
            if (active && (!TgProxy.running || !TgProxy.probePort(timeoutMs = timeoutMs))) {
                restartProxy(reason)
            }
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        screenOn = true
                        runCatching { TgProxy.onScreenState(true) }
                        verifyAsync("выход из сна", 1800)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOn = false
                        runCatching { TgProxy.onScreenState(false) }
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        runCatching { TgProxy.onNetworkChanged() }
                        verifyAsync("энергосбережение")
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        screenReceiver = receiver
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (active && !manualStop) {
            val cfg = runCatching { FrameCraftStore(this).load() }.getOrNull()
            if (cfg?.settings?.tgProxyEnabled == true) {
                TgProxyNotify.wake(this, 1500L)
                verifyAsync("после свайпа")
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        active = false
        watchdog?.interrupt()
        watchdog = null
        keepAlive?.interrupt()
        keepAlive = null
        netCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        netCallback = null
        screenReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
        screenReceiver = null
        if (manualStop) TgProxy.stop()
        super.onDestroy()
    }

    private fun sleepQuietly(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (_: InterruptedException) {
        false
    }

    companion object {
        const val CHANNEL = "framecraft_tg_proxy"
        const val NOTIF_ID = 43
        const val ACTION_START = "dev.framecraft.app.tg.START"
        const val ACTION_STOP = "dev.framecraft.app.tg.STOP"
        const val ACTION_CHECK = "dev.framecraft.app.tg.CHECK"
        const val ACTION_RESTART = "dev.framecraft.app.tg.RESTART"
        private const val SLEEP_CHECK_MS = 150_000L
        private const val KEEPALIVE_MOBILE_MS = 25_000L
        private const val KEEPALIVE_WIFI_MS = 45_000L

        private fun send(context: Context, action: String) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TgProxyService::class.java).setAction(action))
            }
        }

        fun start(context: Context) = send(context, ACTION_START)

        fun check(context: Context) = send(context, ACTION_CHECK)

        fun restart(context: Context) = send(context, ACTION_RESTART)

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, TgProxyService::class.java).setAction(ACTION_STOP)) }
        }

        fun ensureStarted(context: Context) {
            val enabled = runCatching { FrameCraftStore(context).load().settings.tgProxyEnabled }.getOrDefault(false)
            if (enabled) start(context)
        }
    }
}
