package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText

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
import dev.framecraft.app.base.TgProxyStatus
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.data.FrameCraftStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class QuickTileService : TileService() {
    private var scope: CoroutineScope? = null
    private var renderJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        activeTile = WeakReference(this)
        startListening()
    }

    override fun onStopListening() {
        super.onStopListening()
        stopListening()
        if (activeTile?.get() === this) activeTile = null
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTile()
    }

    override fun onDestroy() {
        stopListening()
        if (activeTile?.get() === this) activeTile = null
        super.onDestroy()
    }

    private fun startListening() {
        stopListening()
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        stopRequested.value = false
        renderJob = newScope.launch {
            combine(CoreController.state, TgProxy.status, stopRequested, pulse) { core, tg, stopping, _ ->
                snapshot(core, tg, stopping)
            }
                .distinctUntilChanged()
                .collect { applySnapshot(it) }
        }
    }

    private fun stopListening() {
        renderJob?.cancel()
        renderJob = null
        scope?.cancel()
        scope = null
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(this::toggle) else toggle()
    }

    private fun toggle() {
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        val current = snapshot(CoreController.state.value, TgProxy.status.value, stopRequested.value)
        when (current.phase) {
            Phase.STOPPING -> Unit
            Phase.CONNECTING, Phase.CONNECTED -> stopSession(settings)
            Phase.IDLE, Phase.ERROR -> startSession(settings)
        }
    }

    private fun stopSession(settings: dev.framecraft.app.data.AppSettings?) {
        stopRequested.value = true
        applySnapshot(TileSnapshot(Phase.STOPPING, ""))
        runCatching {
            startService(Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_STOP))
        }
        if (TgProxy.running || settings?.tgProxyEnabled == true) {
            runCatching {
                FrameCraftStore(this).updateSettings { it.copy(tgProxyEnabled = false) }
            }
            runCatching { TgProxyService.stop(this) }
        }
        pulseSync()
    }

    private fun startSession(settings: dev.framecraft.app.data.AppSettings?) {
        if (VpnService.prepare(this) != null) {
            openApp()
            return
        }
        stopRequested.value = false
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
        if (started) {
            applySnapshot(TileSnapshot(Phase.CONNECTING, modeLabel(settings)))
        }
    }

    private enum class Phase { IDLE, CONNECTING, CONNECTED, STOPPING, ERROR }

    private data class TileSnapshot(
        val phase: Phase,
        val mode: String,
        val detail: String = "",
    )

    private fun snapshot(core: CoreState, tg: TgProxyStatus, stopping: Boolean): TileSnapshot {
        val settings = runCatching { FrameCraftStore(this).load().settings }.getOrNull()
        val mode = modeLabel(settings)
        val masque = isMasqueConnected()
        val baseRunning = BaseEngine.isRunning()
        val warpRunning = WarpEngine.isRunning() || masque
        val vpnRunning = FrameCraftVpnService.serviceRunning || core.running || baseRunning || warpRunning
        val connected = core.connected || baseRunning || warpRunning
        val tgRunning = TgProxy.running || tg.running
        val tgStarting = tg.starting && !tgRunning
        if (stopping && !connected && !tgRunning && !vpnRunning) {
            stopRequested.value = false
        }
        return when {
            stopping && (vpnRunning || connected || tgRunning) ->
                TileSnapshot(Phase.STOPPING, mode)
            core.error.isNotBlank() && !connected && !tgRunning ->
                TileSnapshot(Phase.ERROR, mode, core.error)
            connected ->
                TileSnapshot(Phase.CONNECTED, mode)
            vpnRunning || tgStarting ->
                TileSnapshot(Phase.CONNECTING, if (!vpnRunning && tgStarting) "TG" else mode)
            tgRunning ->
                TileSnapshot(Phase.CONNECTED, "TG")
            else -> TileSnapshot(Phase.IDLE, "")
        }
    }

    private fun applySnapshot(value: TileSnapshot) {
        val tile = qsTile ?: return
        val appName = getString(R.string.app_name)
        runCatching { tile.icon = Icon.createWithResource(this, R.drawable.ic_framecraft_tile) }
        tile.label = when (value.phase) {
            Phase.CONNECTED, Phase.CONNECTING -> value.mode.ifBlank { appName }
            else -> appName
        }
        tile.state = when (value.phase) {
            Phase.IDLE -> Tile.STATE_INACTIVE
            Phase.CONNECTING, Phase.CONNECTED -> Tile.STATE_ACTIVE
            Phase.STOPPING, Phase.ERROR -> Tile.STATE_UNAVAILABLE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (value.phase) {
                Phase.CONNECTING -> UiText.get(R.string.ui_podklyuchenie)
                Phase.STOPPING -> UiText.get(R.string.ui_otklyuchenie)
                Phase.ERROR -> value.detail.take(40)
                else -> ""
            }
        }
        runCatching { tile.updateTile() }
    }

    private fun isMasqueConnected(): Boolean {
        val raw = runCatching { WarpEngine.masqueStatusJson() }.getOrNull().orEmpty()
        if (raw.isBlank()) return false
        val phase = runCatching { org.json.JSONObject(raw).optString("phase") }.getOrNull().orEmpty()
        return phase == "connected"
    }

    private fun modeLabel(settings: dev.framecraft.app.data.AppSettings?): String {
        if (settings == null) return getString(R.string.app_name)
        return when (settings.netMode) {
            "base" -> BaseModeCatalog.label(settings.baseMode)
            "ray", "xray" -> "Ray · " + dev.framecraft.app.xray.XrayCatalog.label(settings.xrayMode)
            "tor" -> "Tor"
            "dns" -> "DNS"
            else -> "Turn"
        }
    }

    private fun pulseSync() {
        pulse.value = pulse.value + 1
        activeTile?.get()?.syncTile()
    }

    private fun syncTile() {
        applySnapshot(snapshot(CoreController.state.value, TgProxy.status.value, stopRequested.value))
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
        private val stopRequested = MutableStateFlow(false)
        private val pulse = MutableStateFlow(0)
        private val syncRetryDelays = longArrayOf(0L, 350L, 1000L, 2200L)

        fun requestSync(context: Context) {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, QuickTileService::class.java)
            for (delay in syncRetryDelays) {
                mainHandler.postDelayed({
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        runCatching { TileService.requestListeningState(appCtx, component) }
                    }
                    activeTile?.get()?.pulseSync()
                }, delay)
            }
        }
    }
}
