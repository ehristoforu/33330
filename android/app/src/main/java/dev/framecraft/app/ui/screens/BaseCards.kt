package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText

@Composable
fun BaseAutopilotCard(
    netLabel: String,
    host: String,
    auto: Boolean,
    onAutoChange: (Boolean) -> Unit,
    autoEnabled: Boolean,
    currentLabel: String?,
    customActive: Boolean,
    custom: String,
    onCustomChange: (String) -> Unit,
    customEnabled: Boolean,
    smartRunning: Boolean,
    smartLog: String,
    lastCheck: String,
    onSmartPick: () -> Unit,
    smartEnabled: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Автопилот · $netLabel",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Авто", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Проверка 24 КБ и PQ-TLS 1.8 КБ · $host",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = auto,
                enabled = autoEnabled,
                onCheckedChange = onAutoChange,
            )
        }
        Text(
            "Стратегия сети: ${currentLabel ?: if (customActive) "своя команда" else "не выбрана"}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        AppPrimaryButton(
            text = if (smartRunning) "Подбор…" else "Умный подбор · $netLabel",
            onClick = onSmartPick,
            enabled = smartEnabled && !smartRunning,
            icon = Icons.Filled.Search,
            modifier = Modifier.fillMaxWidth(),
        )
        if (smartLog.isNotBlank()) {
            Text(
                smartLog,
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (lastCheck.isNotBlank()) {
            Text(
                "Последняя проверка: $lastCheck",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedTextField(
            value = if (auto) "" else custom,
            onValueChange = onCustomChange,
            enabled = customEnabled && !auto,
            label = { Text("Своя команда") },
            placeholder = { Text("-s1+h -d3+s ...") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
    }
}

@Composable
fun BaseStrategiesCard(
    total: Int,
    current: BaseStrategy?,
    customActive: Boolean,
    custom: String,
    status: String,
    running: Boolean,
    onAdd: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Стратегии ($total)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        when {
            current != null -> {
                Text(current.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (current.description.isNotBlank()) {
                    HintText(current.description, maxLines = 2)
                }
                if (current.tags.isNotEmpty()) {
                    Text(
                        current.tags.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                    )
                }
            }
            customActive -> {
                Text("Своя команда", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    custom,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            else -> Text(
                if (total == 0) "Стратегии не найдены" else "Стратегия не выбрана — откроется список",
                style = MaterialTheme.typography.bodySmall,
                color = if (total == 0) colors.error else colors.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = "Добавить",
                onClick = onAdd,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Бэкап JSON",
                onClick = onExport,
                enabled = !running,
                modifier = Modifier.weight(1f),
            )
        }
        AppSecondaryButton(
            text = "Импорт TOML / JSON",
            onClick = onImport,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
