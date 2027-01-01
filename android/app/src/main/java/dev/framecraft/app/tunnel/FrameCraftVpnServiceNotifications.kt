package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import dev.framecraft.app.MainActivity
import dev.framecraft.app.R

internal fun FrameCraftVpnService.createChannel() {
    if (Build.VERSION.SDK_INT >= 26) {
        val ch = NotificationChannel(CHANNEL, "FrameCraft", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }
}

internal fun FrameCraftVpnService.notification(text: String): Notification {
    val pi = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val stop = PendingIntent.getService(
        this, 1, Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Builder(this, CHANNEL)
        .setContentTitle("FrameCraft")
        .setContentText(text)
        .setSmallIcon(R.drawable.ic_framecraft_notify)
        .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.ic_framecraft_large))
        .setContentIntent(pi)
        .setDeleteIntent(KeepAliveReceiver.buildVpnRevivePendingIntent(this))
        .addAction(Notification.Action.Builder(null, UiText.get(R.string.ui_stop), stop).build())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setAutoCancel(false)
        .setShowWhen(false)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .build()
}

internal fun FrameCraftVpnService.updateNotification(text: String) {
    val nm = getSystemService(NotificationManager::class.java)
    nm.notify(NOTIF_ID, notification(text))
    QuickTileService.requestSync(this)
}
