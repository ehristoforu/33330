package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
    smartRunning: Boolean,
    smartLog: String,
    lastCheck: String,
    onSmartPick: () -> Unit,
    smartEnabled: Boolean,
    onPick: () -> Unit,
    onCreate: () -> Unit,
    onCatalog: () -> Unit,
    onDiagnostics: () -> Unit,
    diagEnabled: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var showCustom by remember { mutableStateOf(customActive) }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Стратегия · $netLabel", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    currentLabel ?: if (customActive) "Своя команда" else "Не выбрана",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Авто", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Switch(checked = auto, enabled = autoEnabled, onCheckedChange = onAutoChange)
            }
        }
        Text(
            if (auto) "Авто: стратегия подбирается и меняется при сбое и смене сети"
            else "Ручной выбор: выберите стратегию (ML — первая в списке)",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (currentMeta.isNotBlank()) {
            Text(currentMeta, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (lastCheck.isNotBlank()) {
            Text("Последняя проверка: $lastCheck", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = if (smartRunning) "Подбор…" else "Умный подбор",
                onClick = onSmartPick,
                enabled = smartEnabled && !smartRunning,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Выбрать",
                onClick = onPick,
                enabled = customEnabled,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(text = "Создать", onClick = onCreate, enabled = customEnabled, modifier = Modifier.weight(1f))
            AppSecondaryButton(text = "Каталог", onClick = onCatalog, enabled = customEnabled, modifier = Modifier.weight(1f))
            AppSecondaryButton(text = "Диагностика", onClick = onDiagnostics, enabled = diagEnabled, modifier = Modifier.weight(1f))
        }
        AppSecondaryButton(
            text = if (showCustom) "Скрыть свою команду" else "Своя команда",
            onClick = { showCustom = !showCustom },
            enabled = customEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
        if (showCustom) {
            OutlinedTextField(
                value = if (auto) "" else custom,
                onValueChange = onCustomChange,
                enabled = customEnabled && !auto,
                label = { Text("Аргументы (хост ${host.ifBlank { "www.google.com" }})") },
                placeholder = { Text("-s1+s -d3+s --autottl 2:3-12") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
        }
        if (smartLog.isNotBlank()) {
            Text(smartLog, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
