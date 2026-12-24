package dev.framecraft.app.tunnel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.data.FrameCraftStore

class KeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        val pending = goAsync()
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val lock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "framecraft:keepalive")?.apply {
            setReferenceCounted(false)
        }
        Thread({
            try {
                runCatching { lock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
                when (action) {
                    ACTION_REVIVE_PROXY -> reviveProxy(appCtx)
                    ACTION_REVIVE_VPN -> reviveVpn(appCtx)
                }
            } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
                runCatching { pending.finish() }
            }
        }, "framecraft-keepalive").start()
    }

    private fun reviveProxy(appCtx: Context) {
        val cfg = runCatching { FrameCraftStore(appCtx).load() }.getOrNull()
        val shouldRun = TgProxyService.wasDesiredRunning(appCtx) ||
            cfg?.settings?.tgProxyEnabled == true || cfg?.settings?.tgProxyAutoStart == true
        if (!shouldRun) {
            cancelProxyHeartbeat(appCtx)
            return
        }
        if (!TgProxyService.isServiceActive() || !TgProxy.running || !TgProxy.isHealthyStable()) {
            if (!TgProxyService.tryRevive(appCtx)) {
                TgProxyService.fallbackStart(appCtx)
            }
        }
        scheduleProxyHeartbeat(appCtx, DEFAULT_HEARTBEAT_INTERVAL_MS)
    }

    private fun reviveVpn(appCtx: Context) {
        val cfg = runCatching { FrameCraftStore(appCtx).load() }.getOrNull() ?: return
        val desired = FrameCraftVpnService.wasDesiredRunning(appCtx)
        if ((!cfg.settings.autoConnect && !desired) || !cfg.settings.keepConnected) {
            cancelVpnRevive(appCtx)
            return
        }
        if (VpnService.prepare(appCtx) != null) {
            cancelVpnRevive(appCtx)
            return
        }
        if (FrameCraftVpnService.serviceRunning) return
        runCatching {
            ContextCompat.startForegroundService(
                appCtx,
                Intent(appCtx, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
        }
    }

    companion object {
        const val ACTION_REVIVE_PROXY = "dev.framecraft.app.action.REVIVE_PROXY"
        const val ACTION_REVIVE_VPN = "dev.framecraft.app.action.REVIVE_VPN"
        const val DEFAULT_HEARTBEAT_INTERVAL_MS = 150_000L
        const val TASK_REMOVED_REVIVE_DELAY_MS = 1_500L
        private const val WAKE_LOCK_TIMEOUT_MS = 5_000L
        private const val REQ_PROXY = 4101
        private const val REQ_VPN = 4102

        fun buildProxyRevivePendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context.applicationContext,
                REQ_PROXY,
                Intent(context.applicationContext, KeepAliveReceiver::class.java).setAction(ACTION_REVIVE_PROXY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        fun buildVpnRevivePendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context.applicationContext,
                REQ_VPN,
                Intent(context.applicationContext, KeepAliveReceiver::class.java).setAction(ACTION_REVIVE_VPN),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        fun scheduleProxyHeartbeat(context: Context, delayMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS) {
            schedule(context, buildProxyRevivePendingIntent(context), delayMs)
        }

        fun cancelProxyHeartbeat(context: Context) {
            cancel(context, REQ_PROXY, ACTION_REVIVE_PROXY)
        }

        fun scheduleVpnRevive(context: Context, delayMs: Long = TASK_REMOVED_REVIVE_DELAY_MS) {
            schedule(context, buildVpnRevivePendingIntent(context), delayMs)
        }

        fun cancelVpnRevive(context: Context) {
            cancel(context, REQ_VPN, ACTION_REVIVE_VPN)
        }

        private fun schedule(context: Context, pendingIntent: PendingIntent, delayMs: Long) {
            val am = context.applicationContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val triggerAt = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_000L)
            runCatching { am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent) }
        }

        private fun cancel(context: Context, req: Int, action: String) {
            val appCtx = context.applicationContext
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(
                appCtx,
                req,
                Intent(appCtx, KeepAliveReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
            ) ?: return
            runCatching { am.cancel(pi) }
            runCatching { pi.cancel() }
        }
    }
}
