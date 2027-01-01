package dev.framecraft.app.update
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> UpdateDownloader.pause()
            ACTION_RESUME -> UpdateDownloader.resume(this)
            ACTION_CANCEL -> {
                UpdateDownloader.cancel(this)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val state = UpdateDownloader.state.value
        promote(buildNotification(state))
        if (!state.active) {
            stopSelf()
            return START_NOT_STICKY
        }
        observe()
        return START_STICKY
    }

    private fun observe() {
        if (observeJob?.isActive == true) return
        observeJob = scope.launch {
            UpdateDownloader.state.collect { state ->
                if (!state.active) {
                    stopSelf()
                    return@collect
                }
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIF_ID, buildNotification(state))
            }
        }
    }

    private fun promote(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, notification)
            }
        }
    }

    private fun buildNotification(state: UpdateDownloadState): Notification {
        val version = state.release?.version.orEmpty()
        val open = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pause = PendingIntent.getService(
            this,
            21,
            Intent(this, UpdateService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val resume = PendingIntent.getForegroundService(
            this,
            22,
            Intent(this, UpdateService::class.java).setAction(ACTION_RESUME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this,
            23,
            Intent(this, UpdateService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(UiText.get(R.string.ui_obnovlenie_framecraft, if (version.isNotBlank()) " $version" else ""))
            .setContentText(statusText(state))
            .setSmallIcon(dev.framecraft.app.R.drawable.ic_framecraft_notify)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, dev.framecraft.app.R.drawable.ic_framecraft_large))
            .setContentIntent(open)
            .setOngoing(state.active)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (state.active) {
            builder.setProgress(100, state.progress, state.phase == UpdatePhase.VERIFYING)
            if (state.phase == UpdatePhase.RUNNING) {
                builder.addAction(0, UiText.get(R.string.ui_pauza), pause)
            }
            builder.addAction(0, UiText.get(R.string.ui_otmenit), cancel)
        } else if (state.phase == UpdatePhase.PAUSED) {
            builder.addAction(0, UiText.get(R.string.ui_prodolzhit), resume)
            builder.addAction(0, UiText.get(R.string.ui_otmenit), cancel)
        }
        return builder.build()
    }

    private fun statusText(state: UpdateDownloadState): String = when (state.phase) {
        UpdatePhase.RUNNING -> UiText.get(R.string.ui_skachivanie, state.progress)
        UpdatePhase.VERIFYING -> UiText.get(R.string.ui_proverka_sha_256)
        UpdatePhase.PAUSED -> state.error.ifBlank { UiText.get(R.string.ui_pauza) }
        UpdatePhase.READY -> UiText.get(R.string.ui_skachano_otkroyte_prilozhenie_dlya_ustanovki)
        else -> UiText.get(R.string.ui_ozhidanie)
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        scope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, UiText.get(R.string.ui_obnovleniya), NotificationManager.IMPORTANCE_LOW).apply {
                description = UiText.get(R.string.ui_zagruzka_obnovleniy_prilozheniya)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    companion object {
        const val CHANNEL = "framecraft_update_download"
        const val NOTIF_ID = 44
        const val ACTION_SYNC = "dev.framecraft.app.update.SYNC"
        const val ACTION_PAUSE = "dev.framecraft.app.update.PAUSE"
        const val ACTION_RESUME = "dev.framecraft.app.update.RESUME"
        const val ACTION_CANCEL = "dev.framecraft.app.update.CANCEL"

        fun launch(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    appCtx,
                    Intent(appCtx, UpdateService::class.java).setAction(ACTION_SYNC),
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context.applicationContext, UpdateService::class.java)) }
        }
    }
}
