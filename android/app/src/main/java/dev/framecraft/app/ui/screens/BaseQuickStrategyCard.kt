package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun BaseQuickStrategyCard(
    netLabel: String,
    auto: Boolean,
    autoEnabled: Boolean,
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
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    UiText.get(R.string.ui_strategiya, netLabel),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (auto) UiText.get(R.string.ui_avto_8f38b4, currentLabel) else currentLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(UiText.get(R.string.ui_avto), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                AppSwitch(checked = auto, enabled = autoEnabled, onCheckedChange = onAutoChange)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets.forEach { preset ->
                ProtocolChip(
                    label = preset.label,
                    selected = !auto && currentId == preset.id,
                    enabled = presetsEnabled,
                ) { onPickPreset(preset) }
            }
        }
        if (currentMeta.isNotBlank()) {
            Text(
                currentMeta,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (lastCheck.isNotBlank()) {
            Text(
                UiText.get(R.string.ui_proverka_e7485e, lastCheck),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_vse_strategii),
                onClick = onAll,
                enabled = presetsEnabled,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_esche),
                onClick = onMore,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
        }
    }
}
