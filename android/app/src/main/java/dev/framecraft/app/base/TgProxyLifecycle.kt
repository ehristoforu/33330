package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import java.util.concurrent.atomic.AtomicBoolean

class TgProxyLifecycle(
    private val context: Context,
    private val isActive: () -> Boolean,
    private val isEnabled: () -> Boolean,
    private val settings: () -> AppSettings,
    private val onEnsure: (Boolean, String) -> Unit,
    private val onStopRequested: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val networkCheckScheduled = AtomicBoolean(false)
    @Volatile private var pendingForceNetwork = false
    private val networkCheck = Runnable {
        val force = pendingForceNetwork
        pendingForceNetwork = false
        networkCheckScheduled.set(false)
        handleNetworkChange(force)
    }
    private var lastNetworkAt = 0L
    private var tracker: PhysicalNetworkTracker? = null
    private var screenReceiver: BroadcastReceiver? = null
    private val networkRecheck = Runnable {
        if (isActive() && isEnabled() && !TgProxy.isHealthy()) {
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_set_izmenilas_vosstanovlenie))
            onEnsure(false, UiText.get(R.string.ui_smena_seti))
        }
    }

    @Volatile var screenOn = true
        private set
    @Volatile var powerSave = false
        private set

    fun register() {
        refreshPowerFlags()
        registerNetwork()
        registerScreenReceiver()
    }

    fun refreshPowerFlags() {
        val pm = context.getSystemService(PowerManager::class.java)
        val doze = pm?.isDeviceIdleMode == true
        screenOn = (pm?.isInteractive ?: true) && !doze
        powerSave = (pm?.isPowerSaveMode ?: false) || doze
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        tracker?.stop()
        tracker = null
        screenReceiver?.let { r -> runCatching { context.unregisterReceiver(r) } }
        screenReceiver = null
    }

    private fun registerNetwork() {
        if (tracker != null) return
        val tracker = PhysicalNetworkTracker(
            context = context,
            onHandover = { snapshot ->
                if (isActive() && isEnabled()) {
                    val s = settings()
                    if (TgProxy.running) TgProxy.onNetworkHandover(context, s, snapshot)
                    onNetworkEvent(force = true)
                }
            },
            onOffline = {
                if (isActive()) TgProxy.onNetworkOffline()
            },
        )
        tracker.start()
        this.tracker = tracker
    }

    private fun onNetworkEvent(force: Boolean) {
        if (force) pendingForceNetwork = true
        val now = System.currentTimeMillis()
        if (!force && now - lastNetworkAt < 3000L) return
        lastNetworkAt = now
        if (networkCheckScheduled.compareAndSet(false, true)) {
            handler.postDelayed(networkCheck, 1400L)
        }
    }

    private fun handleNetworkChange(forceRestart: Boolean = false) {
        if (!isActive()) return
        if (!isEnabled()) {
            onStopRequested()
            return
        }
        if (!PhysicalNetworkTracker.hasPhysicalLink(context)) return
        if (forceRestart && TgProxy.running) {
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_smena_seti_proverka_kanala))
        }
        val s = settings()
        if (TgProxy.running) {
            val snapshot = tracker?.currentSnapshot
            if (snapshot?.network != null) TgProxy.onNetworkHandover(context, s, snapshot)
        }
        if (!TgProxy.isHealthy()) {
            handler.removeCallbacks(networkRecheck)
            handler.postDelayed(networkRecheck, NETWORK_RECHECK_MS)
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                val pm = context.getSystemService(PowerManager::class.java)
                val doze = pm?.isDeviceIdleMode == true
                val wake = action == Intent.ACTION_SCREEN_ON ||
                    action == Intent.ACTION_USER_PRESENT ||
                    (action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && !doze)
                val sleep = action == Intent.ACTION_SCREEN_OFF ||
                    action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED ||
                    (action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && doze)
                if (!wake && !sleep) return
                refreshPowerFlags()
                val s = settings()
                if (wake) {
                    TgProxy.onScreenWakeup(powerSave, s)
                    TgProxy.pushPowerTelemetry(context)
                    onEnsure(false, UiText.get(R.string.ui_vyhod_iz_sna))
                } else if (sleep) {
                    TgProxy.onScreenState(screenOn, powerSave, s)
                    TgProxy.pushPowerTelemetry(context)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        screenReceiver = receiver
    }

    companion object {
        private const val NETWORK_RECHECK_MS = 1800L
    }
}
