package dev.framecraft.app.tunnel

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dev.framecraft.app.MainActivity
import dev.framecraft.app.R
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.ui.screens.formatRate
import dev.framecraft.app.ui.screens.formatUptime
import java.lang.ref.WeakReference

class QuickTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false
    private val ticker = object : Runnable {
        override fun run() {
            if (!listening) return
            syncTile()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        activeTile = WeakReference(this)
        syncTile()
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 1000L)
        handler.postDelayed({ if (listening) syncTile() }, 300L)
    }

    override fun onStopListening() {
        super.onStopListening()
        listening = false
        handler.removeCallbacks(ticker)
        if (activeTile?.get() === this) activeTile = null
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTile()
    }

    override fun onDestroy() {
        listening = false
        handler.removeCallbacks(ticker)
        if (activeTile?.get() === this) activeTile = null
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        val status = currentStatus(settings)
        if (status.active) {
            runCatching {
                startService(Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_STOP))
            }
            if (TgProxy.running || settings?.tgProxyEnabled == true) {
                runCatching {
                    FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) }
                }
                runCatching { TgProxyService.stop(this) }
            }
            syncTile()
            handler.postDelayed({ syncTile() }, 600L)
            return
        }
        if (VpnService.prepare(this) != null) {
            openApp()
            return
        }
        val started = runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
            true
        }.getOrDefault(false)
        if (started && settings?.tgProxyAutoStart == true && settings.tgProxyEnabled) {
            runCatching { TgProxyService.start(this) }
        }
        syncTile()
        handler.postDelayed({ syncTile() }, 400L)
    }

    private data class Status(
        val active: Boolean,
        val title: String,
        val subtitle: String,
        val state: Int,
    )

    private fun currentStatus(settings: dev.framecraft.app.data.AppSettings?): Status {
        val core = CoreController.state.value
        val telemetry = Telemetry.state.value
        val vpnService = FrameCraftVpnService.serviceRunning
        val vpnRunning = vpnService || core.running || BaseEngine.isRunning()
        val connected = core.connected || BaseEngine.isRunning()
        val error = core.error.isNotBlank() && !connected
        val connecting = vpnRunning && !connected && !error
        val tgStatus = TgProxy.status.value
        val tgRunning = TgProxy.running || tgStatus.running
        val active = vpnRunning || connected || tgRunning
        val mode = modeLabel(settings)
        val stateText = when {
            connecting -> "Подключение…"
            error -> "Ошибка"
            connected -> {
                val since = core.connectedSinceMs
                val uptime = if (since > 0L) formatUptime(System.currentTimeMillis() - since) else ""
                listOfNotNull(uptime.takeIf { it.isNotBlank() }, "↓ ${formatRate(telemetry.downBps)}").joinToString(" · ")
            }
            tgRunning -> "Подключено"
            else -> "Отключено"
        }
        val label = if (!vpnRunning && tgRunning) "TG" else mode
        val title = if (active) label else getString(R.string.app_name)
        val subtitle = if (active) stateText else "$label · $stateText"
        val state = when {
            error -> Tile.STATE_UNAVAILABLE
            active -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        return Status(active = active, title = title, subtitle = subtitle, state = state)
    }

    private fun modeLabel(settings: dev.framecraft.app.data.AppSettings?): String {
        if (settings == null) return "FrameCraft"
        return when (settings.netMode) {
            "base" -> when (BaseModeCatalog.normalize(settings.baseMode)) {
                BaseModeCatalog.AUTOWARP -> "Авто WARP"
                BaseModeCatalog.MASQUE -> "MASQUE"
                BaseModeCatalog.HYBRID -> "Гибрид"
                BaseModeCatalog.AUTO -> "Авто"
                else -> "Base"
            }
            "tor" -> "Tor"
            "dns" -> "DNS"
            else -> "Turn"
        }
    }

    private fun syncTile() {
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        val status = currentStatus(settings)
        updateTile(status)
    }

    private fun updateTile(status: Status) {
        val tile = qsTile ?: return
        tile.state = status.state
        tile.label = status.title
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = status.subtitle
        }
        runCatching { tile.icon = Icon.createWithResource(this, R.drawable.ic_framecraft_tile) }
        runCatching { tile.updateTile() }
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

    companion object {
        @Volatile private var activeTile: WeakReference<QuickTileService>? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        private val syncRetryDelays = longArrayOf(0L, 350L, 1000L, 2200L, 4000L)

        fun requestSync(context: Context) {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, QuickTileService::class.java)
            for (delay in syncRetryDelays) {
                mainHandler.postDelayed({
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        runCatching { TileService.requestListeningState(appCtx, component) }
                    }
                    activeTile?.get()?.syncTile()
                }, delay)
            }
        }
    }
}
