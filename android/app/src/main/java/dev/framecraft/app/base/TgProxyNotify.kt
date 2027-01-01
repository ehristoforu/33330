package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.tunnel.KeepAliveReceiver

object TgProxyNotify {
    const val CHANNEL = "framecraft_tg_proxy"
    const val NOTIF_ID = 43

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, UiText.get(R.string.ui_telegram_servis), NotificationManager.IMPORTANCE_LOW).apply {
                description = UiText.get(R.string.ui_postoyannaya_rabota_lokalnogo_telegram_servisa)
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    fun build(context: Context, text: String): Notification {
        val open = PendingIntent.getActivity(
            context, 10, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getForegroundService(
            context, 11, Intent(context, TgProxyService::class.java).setAction(TgProxyService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val restart = PendingIntent.getForegroundService(
            context, 13, Intent(context, TgProxyService::class.java).setAction(TgProxyService.ACTION_RESTART),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle(UiText.get(R.string.ui_framecraft_telegram_servis))
            .setContentText(text)
            .setSmallIcon(dev.framecraft.app.R.drawable.ic_framecraft_notify)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.resources, dev.framecraft.app.R.drawable.ic_framecraft_large))
            .setContentIntent(open)
            .setDeleteIntent(KeepAliveReceiver.buildProxyRevivePendingIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, UiText.get(R.string.ui_stop), stop)
            .addAction(0, UiText.get(R.string.ui_perezapusk), restart)
            .build()
    }

    fun update(context: Context, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, build(context, text))
    }

    fun wake(context: Context, delayMs: Long) {
        KeepAliveReceiver.scheduleProxyHeartbeat(context, delayMs)
    }
}
