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
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.KeepAliveReceiver
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class TgProxyService : Service() {
    private val ops = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tg-proxy-ops").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkCheckScheduled = AtomicBoolean(false)
    @Volatile private var pendingForceNetwork = false
    private val networkCheck = Runnable {
        val force = pendingForceNetwork
        pendingForceNetwork = false
        networkCheckScheduled.set(false)
        handleNetworkChange(force)
    }
    private val opLock = Any()
    private var opPending = false
    private var forceRestartPending = false
    private var opTaskQueued = false
    private var lastAttemptAt = 0L
    private var failCount = 0

    @Volatile private var active = false
    @Volatile private var manualStop = false
    @Volatile private var screenOn = true
    @Volatile private var lastNetworkAt = 0L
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
        if (action == ACTION_STOP) {
            doStop()
            return Service.START_NOT_STICKY
        }
        if (!isEnabled()) {
            doStop()
            return Service.START_NOT_STICKY
        }
        if (!promote()) {
            TgProxyNotify.wake(this, 1500L)
            stopSelf()
            return Service.START_NOT_STICKY
        }
        manualStop = false
        active = true
        KeepAliveReceiver.scheduleProxyHeartbeat(this, KeepAliveReceiver.DEFAULT_HEARTBEAT_INTERVAL_MS)
        startLoops()
        when (action) {
            ACTION_RESTART -> requestEnsure(forceRestart = true, reason = "перезапуск")
            ACTION_CHECK -> requestEnsure(forceRestart = false, reason = "проверка")
            ACTION_SYNC -> requestEnsure(forceRestart = false, reason = "синхронизация")
            else -> requestEnsure(forceRestart = false, reason = "запуск")
        }
        return Service.START_STICKY
    }

    private fun isEnabled(): Boolean =
        runCatching { FrameCraftStore(this).load().settings.tgProxyEnabled }.getOrDefault(false)

    private fun promote(): Boolean {
        val text = when {
            TgProxy.running && TgProxy.activePort > 0 -> "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}"
            TgProxy.status.value.starting -> "Telegram-сервис запускается"
            else -> "Telegram-сервис"
        }
        val notif = TgProxyNotify.build(this, text)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, notif)
            }
        }.isSuccess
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
                    ensureProxy(restart, reason)
                }
            }
        }.onFailure {
            synchronized(opLock) { opTaskQueued = false }
        }
    }

    private fun ensureProxy(forceRestart: Boolean, reason: String) {
        if (!active || manualStop) return
        if (!isEnabled()) {
            requestStop()
            return
        }
        if (!TgProxy.available) {
            val why = TgProxy.unavailableReason.ifBlank { "библиотека не загружена" }
            CoreController.log("[tg] локальный: ошибка: движок недоступен — $why")
            TgProxyNotify.update(this, "Движок Telegram-сервиса недоступен: $why")
            return
        }
        if (!forceRestart && TgProxy.isHealthy(1000)) {
            failCount = 0
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
            return
        }
        val now = System.currentTimeMillis()
        if (!forceRestart) {
            val cooldown = if (failCount <= 0) 3000L else minOf(60_000L, 3000L * (1L shl failCount.coerceAtMost(4)))
            if (now - lastAttemptAt < cooldown) return
        }
        lastAttemptAt = now
        val cfg = runCatching { FrameCraftStore(this).load() }.getOrNull() ?: return
        val s = cfg.settings
        val secret = TgProxy.ensureSecret(s) { value ->
            FrameCraftStore(this).updateSettings { it.copy(tgProxySecret = value) }
        }
        if (!active || manualStop) return
        val effective = s.copy(tgProxySecret = secret)
        val rc = if (forceRestart) {
            TgProxy.restart(this, effective, secret)
        } else {
            TgProxy.start(this, effective, secret)
        }
        if (rc == 0) {
            failCount = 0
            CoreController.log("[tg] локальный: сервис запущен · 127.0.0.1:${TgProxy.activePort}")
            TgProxyNotify.update(this, "Telegram-сервис работает · 127.0.0.1:${TgProxy.activePort}")
        } else {
            failCount++
            val err = TgProxy.status.value.error.ifBlank { "код $rc" }
            CoreController.log("[tg] локальный: ошибка запуска: $err")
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
                    if (!TgProxy.isHealthy(1200)) {
                        CoreController.log("[tg] локальный: нет ответа, восстановление")
                        requestEnsure(false, "watchdog")
                    }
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

    private fun isVpnNetwork(network: Network): Boolean = runCatching {
        getSystemService(ConnectivityManager::class.java)
            ?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    private fun registerNetwork() {
        if (netCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val physical = java.util.Collections.synchronizedSet(mutableSetOf<Network>())
        var currentNetwork: Network? = null
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (isVpnNetwork(network)) return
                val previous = currentNetwork
                physical.add(network)
                currentNetwork = network
                onNetworkEvent(force = previous != null && previous != network)
            }
            override fun onLost(network: Network) {
                if (isVpnNetwork(network)) return
                physical.remove(network)
                if (currentNetwork == network) currentNetwork = synchronized(physical) { physical.firstOrNull() }
                onNetworkEvent(force = true)
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (isVpnNetwork(network) || network != currentNetwork) return
                onNetworkEvent(force = false)
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(request, cb) }
        netCallback = cb
    }

    private fun onNetworkEvent(force: Boolean) {
        if (force) pendingForceNetwork = true
        val now = System.currentTimeMillis()
        if (!force && now - lastNetworkAt < 3000L) return
        lastNetworkAt = now
        if (networkCheckScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed(networkCheck, if (force) 1200L else 1800L)
        }
    }

    private fun handleNetworkChange(forceRestart: Boolean = false) {
        if (!active || manualStop) return
        if (!isEnabled()) {
            requestStop()
            return
        }
        if (TgProxy.running) runCatching { TgProxy.onNetworkChanged() }
        if (forceRestart && TgProxy.running) {
            CoreController.log("[tg] локальный: смена сети, перезапуск")
            requestEnsure(forceRestart = true, reason = "смена сети")
        } else if (!TgProxy.isHealthy(1500)) {
            CoreController.log("[tg] локальный: сеть изменилась, восстановление")
            requestEnsure(false, "смена сети")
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
                        requestEnsure(false, "выход из сна")
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOn = false
                        runCatching { TgProxy.onScreenState(false) }
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        if (TgProxy.running) runCatching { TgProxy.onNetworkChanged() }
                        requestEnsure(false, "энергосбережение")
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
            requestEnsure(false, "задача закрыта")
            KeepAliveReceiver.scheduleProxyHeartbeat(this, KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS)
            TgProxyNotify.wake(this, 1500L)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun requestStop() {
        manualStop = true
        active = false
        mainHandler.post { doStop() }
    }

    private fun doStop() {
        manualStop = true
        active = false
        watchdog?.interrupt()
        watchdog = null
        keepAlive?.interrupt()
        keepAlive = null
        runCatching {
            ops.execute { runCatching { TgProxy.stop() } }
        }.onFailure {
            runCatching { TgProxy.stop() }
        }
        KeepAliveReceiver.cancelProxyHeartbeat(this)
        CoreController.log("[tg] локальный: остановлен")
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
        val shouldStop = manualStop || !isEnabled()
        if (shouldStop) {
            runCatching { TgProxy.stop() }
        } else {
            TgProxyNotify.wake(this, 1500L)
        }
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
        const val ACTION_SYNC = "dev.framecraft.app.tg.SYNC"
        private const val WATCHDOG_MS = 60_000L
        private const val KEEPALIVE_MOBILE_MS = 45_000L
        private const val KEEPALIVE_WIFI_MS = 75_000L

        @Volatile private var instance: TgProxyService? = null

        private fun send(context: Context, action: String) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TgProxyService::class.java).setAction(action))
            }.onFailure {
                if (action != ACTION_STOP) TgProxyNotify.wake(context, 1500L)
            }
        }

        fun start(context: Context) = send(context, ACTION_START)

        fun sync(context: Context) {
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(false, "синхронизация")
            } else {
                send(context, ACTION_SYNC)
            }
        }

        fun check(context: Context) = send(context, ACTION_CHECK)

        fun restart(context: Context) = send(context, ACTION_RESTART)

        fun stop(context: Context) {
            val inst = instance
            if (inst != null) {
                inst.requestStop()
            } else {
                runCatching { TgProxy.stop() }
            }
            runCatching { context.stopService(Intent(context, TgProxyService::class.java)) }
        }

        fun ensureStarted(context: Context) {
            val enabled = runCatching { FrameCraftStore(context).load().settings.tgProxyEnabled }.getOrDefault(false)
            if (!enabled) return
            val inst = instance
            if (inst != null && inst.active) {
                inst.requestEnsure(false, "приложение")
            } else {
                send(context, ACTION_START)
            }
        }
    }
}
