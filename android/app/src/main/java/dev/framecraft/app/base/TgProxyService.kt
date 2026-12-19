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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.FrameCraftStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class TgProxyService : Service() {
    private val ops = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tg-proxy-ops").apply { isDaemon = true }
    }
    @Volatile private var active = false
    @Volatile private var manualStop = false
    @Volatile private var screenOn = true
    @Volatile private var lastNetworkAt = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkCheckScheduled = AtomicBoolean(false)
    private val networkCheck = Runnable {
        networkCheckScheduled.set(false)
        handleNetworkChange()
    }
    private val opLock = Any()
    private var opPending = false
    private var forceRestartPending = false
    private var opTaskQueued = false
    private var lastAttemptAt = 0L
    private var failCount = 0
    private var watchdog: Thread? = null
    private var keepAlive: Thread? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var screenReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        TgProxyNotify.ensureChannel(this)
        registerNetwork()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        promote()
        if (action == ACTION_STOP) {
            doStop()
            return Service.START_NOT_STICKY
        }
        manualStop = false
        if (!isEnabled()) {
            doStop()
            return Service.START_NOT_STICKY
        }
        active = true
        startLoops()
        when (action) {
            ACTION_RESTART -> requestEnsure(forceRestart = true, reason = "ручной перезапуск")
            ACTION_CHECK -> requestEnsure(forceRestart = false, reason = "проверка")
            else -> requestEnsure(forceRestart = false, reason = "запуск")
        }
        return Service.START_STICKY
    }

    private fun isEnabled(): Boolean =
        runCatching { FrameCraftStore(this).load().settings.tgProxyEnabled }.getOrDefault(false)

    private fun promote() {
        val notif = TgProxyNotify.build(this, "Telegram-сервис работает")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun requestEnsure(forceRestart: Boolean, reason: String) {
        val shouldQueue: Boolean
        synchronized(opLock) {
            opPending = true
            if (forceRestart) forceRestartPending = true
            shouldQueue = !opTaskQueued
            if (shouldQueue) opTaskQueued = true
        }
        if (!shouldQueue) return
        runCatching {
            ops.execute {
                while (true) {
                    var stop = false
                    var restart = false
                    synchronized(opLock) {
                        if (!opPending) {
                            opTaskQueued = false
                            stop = true
                        } else {
                            opPending = false
                            restart = forceRestartPending
                            forceRestartPending = false
                        }
                    }
                    if (stop) break
                    ensureProxy(reason, restart)
                }
            }
        }.onFailure {
            synchronized(opLock) { opTaskQueued = false }
        }
    }

    private fun ensureProxy(reason: String, forceRestart: Boolean) {
        if (!active || manualStop) return
        if (!isEnabled()) {
            active = false
            TgProxy.stop()
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (!TgProxy.available) {
            TgProxyNotify.update(this, "Движок Telegram-сервиса недоступен")
            return
        }
        if (!forceRestart && TgProxy.isHealthy(1200)) {
            failCount = 0
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
            return
        }
        val now = System.currentTimeMillis()
        if (!forceRestart) {
            val cooldown = if (failCount <= 0) 4_000L else minOf(300_000L, 5_000L * (1L shl failCount.coerceAtMost(6)))
            if (now - lastAttemptAt < cooldown) return
        }
        lastAttemptAt = now
        if (forceRestart || TgProxy.running || TgProxy.activePort > 0) {
            TgProxy.markRestart()
            TgProxy.stop()
        }
        val cfg = runCatching { FrameCraftStore(this).load() }.getOrNull() ?: return
        val s = cfg.settings
        val secret = TgProxy.ensureSecret(s) { value ->
            FrameCraftStore(this).updateSettings { it.copy(tgProxySecret = value) }
        }
        if (!active || manualStop) return
        val rc = TgProxy.start(this, s, secret)
        if (rc == 0) {
            failCount = 0
            lastAttemptAt = System.currentTimeMillis()
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
        } else {
            failCount++
            val err = TgProxy.status.value.message.ifBlank { "код $rc" }
            TgProxyNotify.update(this, "Ошибка Telegram-сервиса: $err")
        }
    }

    private fun startLoops() {
        if (watchdog?.isAlive != true) {
            watchdog = thread(name = "tg-proxy-watchdog", isDaemon = true) {
                while (active && !manualStop) {
                    if (!sleepQuietly(WATCHDOG_MS)) break
                    if (!active || manualStop) break
                    if (!isEnabled()) {
                        requestStop()
                        break
                    }
                    if (!TgProxy.isHealthy(1200)) requestEnsure(false, "watchdog")
                }
            }
        }
        if (keepAlive?.isAlive != true) {
            keepAlive = thread(name = "tg-proxy-keepalive", isDaemon = true) {
                while (active && !manualStop) {
                    if (!sleepQuietly(keepAliveIntervalMs())) break
                    if (!active || manualStop) break
                    if (!isEnabled()) {
                        requestStop()
                        break
                    }
                    if (!screenOn) continue
                    if (TgProxy.isHealthy(1000)) continue
                    requestEnsure(false, "keep-alive")
                }
            }
        }
    }

    private fun keepAliveIntervalMs(): Long =
        if (isMobileNetwork()) KEEPALIVE_MOBILE_MS else KEEPALIVE_WIFI_MS

    private fun isMobileNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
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
        if (now - lastNetworkAt < 3000L) return
        lastNetworkAt = now
        if (networkCheckScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed(networkCheck, 2500L)
        }
    }

    private fun handleNetworkChange() {
        if (!active || manualStop) return
        if (!isEnabled()) {
            requestStop()
            return
        }
        if (TgProxy.running) runCatching { TgProxy.onNetworkChanged() }
        if (!TgProxy.isHealthy(1500)) requestEnsure(false, "смена сети")
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        screenOn = true
                        runCatching { TgProxy.onScreenState(true) }
                        requestEnsure(false, "выход из сна")
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOn = false
                        runCatching { TgProxy.onScreenState(false) }
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        if (TgProxy.running) runCatching { TgProxy.onNetworkChanged() }
                        if (!TgProxy.isHealthy(1200)) requestEnsure(false, "энергосбережение")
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
        if (active && !manualStop && isEnabled()) {
            TgProxyNotify.wake(this, 1500L)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun requestStop() {
        mainHandler.post { doStop() }
    }

    private fun doStop() {
        manualStop = true
        active = false
        watchdog?.interrupt()
        watchdog = null
        keepAlive?.interrupt()
        keepAlive = null
        runCatching { ops.execute { runCatching { TgProxy.stop() } } }
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        active = false
        watchdog?.interrupt()
        watchdog = null
        keepAlive?.interrupt()
        keepAlive = null
        mainHandler.removeCallbacksAndMessages(null)
        netCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        netCallback = null
        screenReceiver?.let { r -> runCatching { unregisterReceiver(r) } }
        screenReceiver = null
        ops.shutdownNow()
        runCatching { TgProxy.stop() }
        if (instance === this) instance = null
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
        private const val WATCHDOG_MS = 120_000L
        private const val KEEPALIVE_MOBILE_MS = 45_000L
        private const val KEEPALIVE_WIFI_MS = 75_000L

        @Volatile private var instance: TgProxyService? = null

        private fun send(context: Context, action: String) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TgProxyService::class.java).setAction(action))
            }
        }

        fun start(context: Context) {
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(false, "запуск")
                return
            }
            send(context, ACTION_START)
        }

        fun check(context: Context) {
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(false, "проверка")
                return
            }
            send(context, ACTION_CHECK)
        }

        fun restart(context: Context) {
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(true, "ручной перезапуск")
                return
            }
            send(context, ACTION_RESTART)
        }

        fun stop(context: Context) {
            val inst = instance
            if (inst != null) {
                inst.requestStop()
                return
            }
            runCatching { TgProxy.stop() }
            runCatching { context.stopService(Intent(context, TgProxyService::class.java)) }
        }

        fun ensureStarted(context: Context) {
            val enabled = runCatching { FrameCraftStore(context).load().settings.tgProxyEnabled }.getOrDefault(false)
            if (!enabled) return
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(false, "приложение")
                return
            }
            send(context, ACTION_START)
        }
    }
}
