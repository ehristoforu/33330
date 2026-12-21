package dev.framecraft.app.tunnel

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.data.FrameCraftStore

class QuickTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        val active = isActive()
        if (active) {
            runCatching {
                startService(Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_STOP))
            }
            if (TgProxy.running || tgProxyEnabled()) {
                runCatching {
                    FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) }
                }
                runCatching { TgProxyService.stop(this) }
            }
            updateTile(false)
            return
        }
        val vpnActive = FrameCraftVpnService.serviceRunning || CoreController.isRunning() || BaseEngine.isRunning()
        if (!vpnActive && settings?.tgProxyAutoStart == true && VpnService.prepare(this) != null) {
            runCatching {
                FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = true) }
                TgProxyService.start(this)
            }
            updateTile(true)
            return
        }
        if (VpnService.prepare(this) == null) {
            val started = runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
                )
                true
            }.getOrDefault(false)
            if (started && settings?.tgProxyAutoStart == true) {
                runCatching { TgProxyService.start(this) }
            }
            updateTile(started || TgProxy.running)
        } else {
            openApp()
        }
    }

    private fun tgProxyEnabled(): Boolean =
        runCatching { FrameCraftStore(this).load().settings.tgProxyEnabled }.getOrDefault(false)

    private fun isActive(): Boolean =
        FrameCraftVpnService.serviceRunning || CoreController.isRunning() || BaseEngine.isRunning() || TgProxy.running

    private fun syncTile() {
        updateTile(isActive())
    }

    private fun updateTile(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val vpnActive = FrameCraftVpnService.serviceRunning || CoreController.isRunning() || BaseEngine.isRunning()
            tile.subtitle = when {
                !active -> "Отключено"
                vpnActive && TgProxy.running -> "VPN · TG"
                vpnActive -> "Подключено"
                else -> "Telegram-сервис"
            }
        }
        runCatching { tile.icon = Icon.createWithResource(this, R.drawable.ic_framecraft) }
        runCatching { tile.updateTile() }
    }

    companion object {
        fun requestSync(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    TileService.requestListeningState(
                        context.applicationContext,
                        ComponentName(context.applicationContext, QuickTileService::class.java),
                    )
                }
            }
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            runCatching { startActivityAndCollapse(pi) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { startActivityAndCollapse(intent) }
        }
    }
}
