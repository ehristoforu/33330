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

internal fun tgProxyServiceTryRevive(context: Context): Boolean {
    val appCtx = context.applicationContext
    val inst = TgProxyService.instance
    if (inst != null && inst.active && !inst.manualStop) {
        inst.runner.requestEnsure(false, "keepalive")
        return true
    }
    return runCatching {
        ContextCompat.startForegroundService(
            appCtx,
            Intent(appCtx, TgProxyService::class.java).setAction(TgProxyService.ACTION_START),
        )
        true
    }.getOrDefault(false)
}

internal fun tgProxyServiceFallbackStart(context: Context) {
    val appCtx = context.applicationContext
    val s = runCatching { FrameCraftStore(appCtx).load().settings }.getOrNull() ?: return
    if (!s.tgProxyEnabled && !s.tgProxyAutoStart) return
    if (!TgProxy.available) return
    val secret = runCatching {
        TgProxy.ensureSecret(s) { value ->
            FrameCraftStore(appCtx).updateSettings { it.copy(tgProxySecret = value) }
        }
    }.getOrNull() ?: return
    val effective = s.copy(tgProxySecret = secret)
    val network = TgProxy.currentNetwork(
        appCtx,
        maxOf(PhysicalNetworkTracker.currentGeneration(), MirrlyEngine.currentGeneration.coerceAtLeast(1L)),
    )
    val rc = runCatching { TgProxy.start(appCtx, effective, secret, network) }.getOrDefault(-1)
    if (rc == 0) {
        val endpoint = "${TgProxy.status.value.host}:${TgProxy.activePort}"
        CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_servis_podnyat_v_fone, endpoint))
        TgProxyNotify.update(appCtx, UiText.get(R.string.ui_telegram_servis_rabotaet, endpoint))
    }
}

private fun tgProxyServiceSend(context: Context, action: String) {
    runCatching {
        ContextCompat.startForegroundService(context, Intent(context, TgProxyService::class.java).setAction(action))
    }.onFailure {
        if (action != TgProxyService.ACTION_STOP) {
            val appCtx = context.applicationContext
            Thread({ tgProxyServiceFallbackStart(appCtx) }, "tg-proxy-fallback").start()
            TgProxyNotify.wake(appCtx, 5000L)
        }
    }
}

internal fun tgProxyServiceStart(context: Context) = tgProxyServiceSend(context, TgProxyService.ACTION_START)

internal fun tgProxyServiceSync(context: Context) {
    val inst = TgProxyService.instance
    if (inst != null && inst.active) {
        inst.runner.requestEnsure(false, UiText.get(R.string.ui_sinhronizatsiya))
    } else {
        tgProxyServiceSend(context, TgProxyService.ACTION_SYNC)
    }
}

internal fun tgProxyServiceCheck(context: Context) = tgProxyServiceSend(context, TgProxyService.ACTION_CHECK)

internal fun tgProxyServiceRestart(context: Context) = tgProxyServiceSend(context, TgProxyService.ACTION_RESTART)

internal fun tgProxyServiceStop(context: Context) {
    TgProxyService.setDesiredRunning(context, false)
    KeepAliveReceiver.cancelProxyHeartbeat(context)
    val inst = TgProxyService.instance
    if (inst != null) {
        inst.requestStop()
    } else {
        runCatching { TgProxy.stop() }
    }
    runCatching { context.stopService(Intent(context, TgProxyService::class.java)) }
}

internal fun tgProxyServiceEnsureStarted(context: Context) {
    val s = runCatching { FrameCraftStore(context).load().settings }.getOrNull() ?: return
    if (!s.tgProxyEnabled && !s.tgProxyAutoStart && !TgProxyService.wasDesiredRunning(context)) return
    val inst = TgProxyService.instance
    if (inst != null && inst.active) {
        inst.runner.requestEnsure(false, UiText.get(R.string.ui_prilozhenie))
    } else {
        tgProxyServiceSend(context, TgProxyService.ACTION_START)
    }
}

internal fun tgProxyServiceStartIfAutoSettings(context: Context) {
    val s = runCatching { FrameCraftStore(context).load().settings }.getOrNull() ?: return
    if (s.tgProxyEnabled || s.tgProxyAutoStart || TgProxyService.wasDesiredRunning(context)) tgProxyServiceSend(context, TgProxyService.ACTION_START)
}
