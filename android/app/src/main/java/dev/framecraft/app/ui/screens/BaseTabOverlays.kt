package dev.framecraft.app.ui.screens

import androidx.compose.runtime.Composable
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.connect.BaseModeCatalog

@Composable
fun BaseTabOverlays(
    vm: AppViewModel,
    showPicker: Boolean,
    strategies: List<BaseStrategy>,
    currentId: String,
    coreRunning: Boolean,
    onPickStrategy: (BaseStrategy) -> Unit,
    onDismissPicker: () -> Unit,
    showCreate: Boolean,
    host: String,
    existingCount: Int,
    running: Boolean,
    onCreate: (String) -> Boolean,
    onPickFile: () -> Unit,
    onSelectSaved: (BaseStrategy) -> Unit,
    onDismissCreate: () -> Unit,
    showNetTest: Boolean,
    strategy: BaseStrategy?,
    onDismissNetTest: () -> Unit,
    onApplyMode: (String) -> Unit,
) {
    BasePickerOverlay(
        show = showPicker,
        strategies = strategies,
        selectedId = currentId,
        running = coreRunning,
        onPick = onPickStrategy,
        onDismiss = onDismissPicker,
    )
    BaseCreateOverlay(
        show = showCreate,
        vm = vm,
        host = host,
        existingCount = existingCount,
        engineBusy = running,
        onCreate = onCreate,
        onPickFile = onPickFile,
        onSelectSaved = onSelectSaved,
        onDismiss = onDismissCreate,
    )
    NetworkTestSheet(
        visible = showNetTest,
        strategy = strategy,
        onDismiss = onDismissNetTest,
        onApplyMode = onApplyMode,
        onReport = { report ->
            vm.updateSettings {
                it.copy(
                    modeAutoResult = report.modeRecommendation,
                    modeAutoReason = report.modeReason.take(200),
                )
            }
        },
    )
}
