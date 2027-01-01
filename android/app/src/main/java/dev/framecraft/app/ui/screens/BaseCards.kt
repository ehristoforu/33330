package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
fun BaseStrategyCard(
    netLabel: String,
    host: String,
    auto: Boolean,
    onAutoChange: (Boolean) -> Unit,
    autoEnabled: Boolean,
    currentLabel: String?,
    currentMeta: String,
    customActive: Boolean,
    custom: String,
    onCustomChange: (String) -> Unit,
    customEnabled: Boolean,
    lastCheck: String,
    onPick: () -> Unit,
    onCreate: () -> Unit,
    onDiagnostics: () -> Unit,
    diagEnabled: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var showCustom by remember { mutableStateOf(customActive) }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(UiText.get(R.string.ui_strategiya, netLabel), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    currentLabel ?: if (customActive) UiText.get(R.string.ui_svoya_komanda) else UiText.get(R.string.ui_ne_vybrana),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(UiText.get(R.string.ui_avto_strategiya), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                AppSwitch(checked = auto, enabled = autoEnabled, onCheckedChange = onAutoChange)
            }
        }
        Text(
            if (auto) UiText.get(R.string.ui_podbor_i_smena_strategii_pri_sboe_i_smene_seti)
            else UiText.get(R.string.ui_ruchnoy_vybor_strategii),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (currentMeta.isNotBlank()) {
            Text(currentMeta, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (lastCheck.isNotBlank()) {
            Text(UiText.get(R.string.ui_poslednyaya_proverka, lastCheck), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
        AppPrimaryButton(
            text = UiText.get(R.string.ui_vybrat),
            onClick = onPick,
            enabled = customEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(text = UiText.get(R.string.ui_sozdat), onClick = onCreate, enabled = customEnabled, modifier = Modifier.weight(1f))
            AppSecondaryButton(text = UiText.get(R.string.ui_diagnostika), onClick = onDiagnostics, enabled = diagEnabled, modifier = Modifier.weight(1f))
        }
        AppSecondaryButton(
            text = if (showCustom) UiText.get(R.string.ui_svernut_svoyu_komandu) else UiText.get(R.string.ui_svoya_komanda),
            onClick = { showCustom = !showCustom },
            enabled = customEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
        if (showCustom) {
            OutlinedTextField(
                value = if (auto) "" else custom,
                onValueChange = onCustomChange,
                enabled = customEnabled && !auto,
                label = { Text(UiText.get(R.string.ui_argumenty_host, host.ifBlank { "www.google.com" })) },
                placeholder = { Text("-s1+s -d3+s --autottl 2:3-12") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
        }
    }
}
