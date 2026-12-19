package dev.framecraft.app.base

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.framecraft.app.MainActivity

object TgProxyNotify {
    const val CHANNEL = "framecraft_tg_proxy"
    const val NOTIF_ID = 43

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Telegram-сервис", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Постоянная работа локального Telegram-сервиса"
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
        val check = PendingIntent.getForegroundService(
            context, 12, Intent(context, TgProxyService::class.java).setAction(TgProxyService.ACTION_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val restart = PendingIntent.getForegroundService(
            context, 13, Intent(context, TgProxyService::class.java).setAction(TgProxyService.ACTION_RESTART),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle("FrameCraft · Telegram-сервис")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(open)
            .setDeleteIntent(check)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Стоп", stop)
            .addAction(0, "Перезапуск", restart)
            .build()
    }

    fun update(context: Context, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, build(context, text))
    }

    fun wake(context: Context, delayMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getForegroundService(
            context,
            14,
            Intent(context, TgProxyService::class.java).setAction(TgProxyService.ACTION_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pi)
        }
    }
}
