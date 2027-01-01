package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.KeepAliveReceiver
import dev.framecraft.app.tunnel.QuickTileService
import kotlin.concurrent.thread

class TgProxyService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile internal var active = false
    @Volatile internal var manualStop = false
    @Volatile private var promoteFailed = false
    private var watchdog: Thread? = null
    private var keepAlive: Thread? = null
    private val lifecycle: TgProxyLifecycle by lazy {
        TgProxyLifecycle(
            context = this,
            isActive = { active && !manualStop },
            isEnabled = { isEnabled() },
            settings = { currentSettings() },
            onEnsure = { force, reason -> runner.requestEnsure(force, reason) },
            onStopRequested = { requestStop() },
        )
    }
    internal val runner: TgProxyRunner by lazy {
        TgProxyRunner(
            context = this,
            isActive = { active && !manualStop },
            isEnabled = { isEnabled() },
            settings = { currentSettings() },
            screenOn = { lifecycle.screenOn },
            onAutoStop = { requestStop() },
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        TgProxyNotify.ensureChannel(this)
        MirrlyEngine.attachVpnProtector { fd -> dev.framecraft.app.tunnel.FrameCraftVpnService.protectExternalFd(fd) }
        lifecycle.register()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            doStop()
            return Service.START_NOT_STICKY
        }
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        if (settings != null && !settings.tgProxyEnabled && settings.tgProxyAutoStart && action != ACTION_CHECK) {
            FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = true) }
        }
        if (!isEnabled()) {
            doStop()
            return Service.START_NOT_STICKY
        }
        if (!promote()) {
            promoteFailed = true
            stopSelf()
            return Service.START_NOT_STICKY
        }
        promoteFailed = false
        manualStop = false
        active = true
        setDesiredRunning(this, true)
        lifecycle.refreshPowerFlags()
        KeepAliveReceiver.scheduleProxyHeartbeat(this, KeepAliveReceiver.DEFAULT_HEARTBEAT_INTERVAL_MS)
        startLoops()
        when (action) {
            ACTION_RESTART -> runner.requestEnsure(forceRestart = true, reason = UiText.get(R.string.ui_perezapusk_d182a3))
            ACTION_CHECK -> runner.requestEnsure(forceRestart = false, reason = UiText.get(R.string.ui_proverka_2f2dc2))
            ACTION_SYNC -> runner.requestEnsure(forceRestart = false, reason = UiText.get(R.string.ui_sinhronizatsiya))
            else -> runner.requestEnsure(forceRestart = false, reason = UiText.get(R.string.ui_zapusk_2607e7))
        }
        QuickTileService.requestSync(this)
        return Service.START_STICKY
    }

    private fun isEnabled(): Boolean =
        runCatching { FrameCraftStore(this).load().settings.tgProxyEnabled }.getOrDefault(false)

    private fun currentSettings(): AppSettings =
        runCatching { FrameCraftStore(this).load().settings }.getOrNull() ?: AppSettings()

    private fun promote(): Boolean {
        val text = when {
            TgProxy.running && TgProxy.activePort > 0 ->
                UiText.get(R.string.ui_telegram_servis_rabotaet_e2cbfb, TgProxy.status.value.host, TgProxy.activePort)
            TgProxy.status.value.starting -> UiText.get(R.string.ui_telegram_servis_zapuskaetsya)
            else -> UiText.get(R.string.ui_telegram_servis)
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
                    TgProxy.pushPowerTelemetry(this@TgProxyService)
                    if (!TgProxy.isHealthyStable()) {
                        CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_net_otveta_vosstanovlenie))
                        runner.requestEnsure(false, "watchdog")
                    } else if (runner.maybeAutoStopIdle()) {
                        break
                    }
                }
            }
        }
        if (keepAlive?.isAlive != true) {
            keepAlive = thread(name = "tg-proxy-keepalive", isDaemon = true) {
                while (active && !manualStop) {
                    if (!sleepQuietly(if (isMobileNetwork()) KEEPALIVE_MOBILE_MS else KEEPALIVE_WIFI_MS)) break
                    if (!active || manualStop) break
                    if (!isEnabled()) {
                        requestStop()
                        break
                    }
                    if (!lifecycle.screenOn) continue
                    if (TgProxy.isHealthyStable()) continue
                    runner.requestEnsure(false, "keep-alive")
                }
            }
        }
    }

    private fun isMobileNetwork(): Boolean {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ||
            !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (active && !manualStop && isEnabled()) {
            runner.requestEnsure(false, UiText.get(R.string.ui_zadacha_zakryta))
            KeepAliveReceiver.scheduleProxyHeartbeat(this, KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS)
        }
        super.onTaskRemoved(rootIntent)
    }

    internal fun requestStop() {
        manualStop = true
        active = false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            doStop()
        } else {
            mainHandler.post { doStop() }
        }
    }

    private fun doStop() {
        manualStop = true
        active = false
        setDesiredRunning(this, false)
        runCatching { FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) } }
        watchdog?.interrupt()
        watchdog = null
        keepAlive?.interrupt()
        keepAlive = null
        runCatching { runner.stopEngine() }
        KeepAliveReceiver.cancelProxyHeartbeat(this)
        CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_ostanovlen))
        QuickTileService.requestSync(this)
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
        lifecycle.stop()
        runner.shutdown()
        val shouldStop = manualStop || !isEnabled()
        if (shouldStop) {
            setDesiredRunning(this, false)
            runCatching { TgProxy.stop() }
        } else {
            val delay = if (promoteFailed) 30_000L else KeepAliveReceiver.TASK_REMOVED_REVIVE_DELAY_MS
            KeepAliveReceiver.scheduleProxyHeartbeat(this, delay)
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
        private const val KEEPALIVE_MOBILE_MS = 35_000L
        private const val KEEPALIVE_WIFI_MS = 60_000L

        @Volatile internal var instance: TgProxyService? = null

        private const val PREF_STATE = "framecraft_tg_state"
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

        fun isServiceActive(): Boolean = instance?.active == true

        fun tryRevive(context: Context): Boolean = tgProxyServiceTryRevive(context)

        fun fallbackStart(context: Context) = tgProxyServiceFallbackStart(context)

        fun start(context: Context) = tgProxyServiceStart(context)

        fun sync(context: Context) = tgProxyServiceSync(context)

        fun check(context: Context) = tgProxyServiceCheck(context)

        fun restart(context: Context) = tgProxyServiceRestart(context)

        fun stop(context: Context) = tgProxyServiceStop(context)

        fun ensureStarted(context: Context) = tgProxyServiceEnsureStarted(context)

        fun startIfAutoSettings(context: Context) = tgProxyServiceStartIfAutoSettings(context)
    }
}
