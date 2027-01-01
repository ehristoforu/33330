package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.BaseEngineStats
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.ConnectionHeroCard

@Composable
fun BaseTabMain(
    vm: AppViewModel,
    modeLabel: String,
    netLabel: String,
    heroTitle: String,
    heroSubtitle: String,
    stateLabel: String,
    stateTone: Color,
    base: BaseEngineStats?,
    downBps: Long,
    upBps: Long,
    coreRunning: Boolean,
    coreConnected: Boolean,
    cooldown: Int,
    running: Boolean,
    settings: AppSettings,
    status: String,
    onStatus: (String) -> Unit,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
    onEnrollWarp: () -> Unit,
    onPrepareMasque: () -> Unit,
    onRunTest: () -> Unit,
    strategyRelevant: Boolean,
    auto: Boolean,
    onAutoChange: (Boolean) -> Unit,
    currentLabel: String,
    currentMeta: String,
    lastCheck: String,
    currentId: String,
    presets: List<BaseStrategy>,
    presetsEnabled: Boolean,
    onPickPreset: (BaseStrategy) -> Unit,
    onAll: () -> Unit,
    onMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(title = "Base", subtitle = "$modeLabel · $netLabel", showTitle = false)

        ConnectionHeroCard(
            title = heroTitle,
            subtitle = heroSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = UiText.get(R.string.ui_proverka_seti),
            secondaryIcon = Icons.Filled.PowerSettingsNew,
            secondaryEnabled = !coreRunning,
            onSecondary = onSecondary,
            primaryLabel = when {
                coreConnected -> UiText.get(R.string.ui_stop)
                coreRunning -> UiText.get(R.string.ui_otmena)
                cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
                else -> UiText.get(R.string.ui_zapustit)
            },
            primaryEnabled = running || cooldown == 0,
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            primaryContentColor = if (running) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            onPrimary = onPrimary,
        ) {
            if (base != null) {
                Text(
                    "↓ ${formatRate(downBps)} · ↑ ${formatRate(upBps)} · TCP ${base.activeTcp} · DoH ${base.dohQueries}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }

        BaseModeCard(
            vm = vm,
            settings = settings,
            running = running,
            status = status,
            onStatus = onStatus,
            onEnrollWarp = onEnrollWarp,
            onPrepareMasque = onPrepareMasque,
            onRunTest = onRunTest,
        )

        ProbeCard(vm = vm)

        if (strategyRelevant) {
            BaseQuickStrategyCard(
                netLabel = netLabel,
                auto = auto,
                autoEnabled = !coreRunning,
                onAutoChange = onAutoChange,
                currentLabel = currentLabel,
                currentMeta = currentMeta,
                lastCheck = lastCheck,
                currentId = currentId,
                presets = presets,
                presetsEnabled = presetsEnabled,
                onPickPreset = onPickPreset,
                onAll = onAll,
                onMore = onMore,
            )
        }
    }
}
