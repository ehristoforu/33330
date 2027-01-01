package dev.framecraft.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.tunnel.CoreState
import dev.framecraft.app.ui.components.NetModeSwitch
import dev.framecraft.app.ui.components.StatusStrip

@Composable
internal fun FrameCraftStatusHeader(
    vm: AppViewModel,
    cfg: AppConfig,
    core: CoreState,
    netMode: String,
    tgOpen: Boolean,
    onTgOpenChange: (Boolean) -> Unit,
    onSwitchToTab: (Int) -> Unit,
) {
    val torRouter by vm.torRouter.collectAsStateWithLifecycle()
    val torProgress by vm.torProgress.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val probe by vm.probes.collectAsStateWithLifecycle()
    val tgStatus by TgProxy.status.collectAsStateWithLifecycle()
    val tgRemoteState by vm.tgRemoteState.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NetModeSwitch(
            mode = netMode,
            enabled = !(core.running || core.connected),
            tgOpen = tgOpen,
            tgRunning = cfg.settings.tgProxyEnabled && (tgStatus.running || TgProxy.running),
            tgBusy = tgRemoteState.busy,
            onChange = { mode ->
                if (mode != cfg.settings.netMode) {
                    vm.setNetMode(mode)
                }
                if (tgOpen) {
                    onSwitchToTab(0)
                }
            },
            onTgClick = {
                onTgOpenChange(!tgOpen)
            },
        )
        StatusStrip(
            core = core,
            netMode = netMode,
            baseMode = cfg.settings.baseMode,
            tor = torRouter,
            torProgress = torProgress,
            speedBps = telemetry.downBps.toFloat(),
            upSpeedBps = telemetry.upBps.toFloat(),
            probe = probe,
            onOpenLogs = {
                onSwitchToTab(4)
            },
        )
    }
}
