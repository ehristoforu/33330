package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.DragSheet

@Composable
fun BaseMoreDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    vm: AppViewModel,
    running: Boolean,
    coreRunning: Boolean,
    diagAllowed: Boolean,
    host: String,
    wifi: Boolean,
    auto: Boolean,
    currentLabel: String?,
    currentMeta: String,
    lastCheck: String,
    customActive: Boolean,
    custom: String,
    currentStrategy: BaseStrategy?,
    onAutoChange: (Boolean) -> Unit,
    onCustomApply: (String) -> Unit,
    onPick: () -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit,
    onDiagnostics: () -> Unit,
    onFlows: () -> Unit,
    onStrategies: (List<BaseStrategy>) -> Unit,
    onStatus: (String) -> Unit,
) {
    if (!visible) return
    var customDraft by remember(custom, visible) { mutableStateOf(custom) }
    DragSheet(visible = visible, onDismiss = onDismiss, partiallyExpanded = true) { close ->
        Text(UiText.get(R.string.ui_nastroyki_base), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
                Text(
                    currentLabel ?: if (auto) UiText.get(R.string.ui_avto_podbor) else UiText.get(R.string.ui_strategiya_ne_vybrana),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                if (currentMeta.isNotBlank()) {
                    Text(
                        currentMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (lastCheck.isNotBlank()) {
                    Text(
                        UiText.get(R.string.ui_poslednyaya_proverka, lastCheck),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                SwitchRow(
                    title = UiText.get(R.string.ui_avto_strategiya),
                    checked = auto,
                    enabled = !coreRunning,
                    onChange = onAutoChange,
                )
                OutlinedTextField(
                    value = if (auto) "" else customDraft,
                    onValueChange = { customDraft = it },
                    enabled = !coreRunning && !auto,
                    label = { Text(UiText.get(R.string.ui_komanda_vruchnuyu_host, host.ifBlank { "www.youtube.com" })) },
                    placeholder = { Text("-s1+s -d3+s --autottl 2:3-12") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_primenit_komandu),
                    onClick = { onCustomApply(customDraft) },
                    enabled = !coreRunning && !auto && customDraft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    height = 44.dp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_vse_strategii),
                        onClick = onPick,
                        enabled = !coreRunning,
                        modifier = Modifier.weight(1f),
                        height = 44.dp,
                    )
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_sozdat),
                        onClick = onCreate,
                        enabled = !coreRunning,
                        modifier = Modifier.weight(1f),
                        height = 44.dp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_import),
                        onClick = onImport,
                        enabled = !coreRunning,
                        modifier = Modifier.weight(1f),
                        height = 44.dp,
                    )
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_diagnostika),
                        onClick = onDiagnostics,
                        enabled = diagAllowed,
                        modifier = Modifier.weight(1f),
                        height = 44.dp,
                    )
                }
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_inspektor_potokov),
                    onClick = onFlows,
                    enabled = true,
                    modifier = Modifier.fillMaxWidth(),
                    height = 44.dp,
                )
                Text(UiText.get(R.string.ui_proverka_strategii), style = MaterialTheme.typography.labelMedium)
                BaseStrategyTestControl(
                    vm = vm,
                    strategyProvider = {
                        currentStrategy ?: if (customActive) BaseStrategies.custom(custom) else null
                    },
                    engineBusy = running,
                    skipBuildCheck = customActive,
                )
                BaseAutopilotCard(
                    vm = vm,
                    running = running,
                    host = host,
                    wifi = wifi,
                    onStrategies = onStrategies,
                    onStatus = onStatus,
                )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(onClick = close) { Text(UiText.get(R.string.ui_gotovo)) }
        }
    }
}
