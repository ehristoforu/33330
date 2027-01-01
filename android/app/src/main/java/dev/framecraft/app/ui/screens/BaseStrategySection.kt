package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BaseStrategySection(
    vm: AppViewModel,
    netLabel: String,
    host: String,
    wifi: Boolean,
    running: Boolean,
    coreRunning: Boolean,
    diagAllowed: Boolean,
    auto: Boolean,
    currentLabel: String?,
    currentMeta: String,
    customActive: Boolean,
    custom: String,
    currentId: String,
    currentStrategy: BaseStrategy?,
    lastCheck: String,
    onAutoChange: (Boolean) -> Unit,
    onCustomChange: (String) -> Unit,
    onPick: () -> Unit,
    onCreate: () -> Unit,
    onStrategies: (List<BaseStrategy>) -> Unit,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var diagReport by remember { mutableStateOf("") }
    var diagBusy by remember { mutableStateOf(false) }
    BaseStrategyCard(
        netLabel = netLabel,
        host = host,
        auto = auto,
        onAutoChange = onAutoChange,
        autoEnabled = !coreRunning,
        currentLabel = currentLabel,
        currentMeta = currentMeta,
        customActive = customActive,
        custom = custom,
        onCustomChange = onCustomChange,
        customEnabled = !coreRunning && !auto,
        lastCheck = lastCheck,
        onPick = onPick,
        onCreate = onCreate,
        onDiagnostics = {
            val target = currentStrategy ?: if (customActive) BaseStrategies.custom(currentId.removePrefix("cmd:")) else null
            diagBusy = true
            diagReport = UiText.get(R.string.ui_proverka)
            scope.launch {
                diagReport = try {
                    withContext(Dispatchers.IO) {
                        BaseDiagnostics.run(ctx, target, host, 3500)
                    }.text()
                } catch (t: Throwable) {
                    UiText.get(R.string.ui_oshibka_diagnostiki, t.message ?: t.javaClass.simpleName)
                } finally {
                    diagBusy = false
                }
            }
        },
        diagEnabled = diagAllowed && !diagBusy,
    )
    BaseAutopilotCard(
        vm = vm,
        running = running,
        host = host,
        wifi = wifi,
        onStrategies = onStrategies,
        onStatus = onStatus,
    )
    BaseDiagnosticsOverlay(report = diagReport, onDismiss = { diagReport = "" })
}
