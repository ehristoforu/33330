package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.dns.DnsRuntimeState
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun DnsHeroCard(
    coreTitle: String,
    subtitle: String,
    coreRunning: Boolean,
    coreConnected: Boolean,
    coreError: Boolean,
    routerMessage: String,
    routerError: Boolean,
    runtime: DnsRuntimeState,
    cooldown: Int,
    onOpenProfiles: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val statusLabel = when {
        coreConnected -> "Подключено"
        coreRunning -> "Подключение…"
        coreError -> "Ошибка"
        else -> "Отключено"
    }
    val tone = when {
        coreConnected -> FrameCraftColors.connected
        coreRunning -> colors.primary
        coreError -> colors.error
        else -> colors.onSurfaceVariant
    }
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DnsOrb(
                active = coreConnected,
                busy = coreRunning,
                error = coreError && !coreRunning,
                progress = if (runtime.percent > 0) runtime.percent / 100f else null,
                modifier = Modifier.size(74.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        coreTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Pill(statusLabel, tone = tone)
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (coreRunning && runtime.hasProgress) {
            val label = runtime.phaseLabel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                if (runtime.percent > 0) {
                    Text("${runtime.percent}%", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            LinearProgressIndicator(
                progress = { (runtime.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp),
            )
            if (runtime.total > 0) {
                Text(
                    "Резолверы: ${runtime.completed}/${runtime.total} · рабочих ${runtime.valid} · отклонено ${runtime.rejected}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (runtime.hasTraffic) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DnsMetric("Скорость", runtime.speedText(), Modifier.weight(1.3f))
                DnsMetric("Трафик", runtime.trafficText(), Modifier.weight(1f))
                DnsMetric("Потери", "%.1f%%".format(runtime.lossPercent), Modifier.weight(0.8f))
            }
            if (runtime.activeResolverCount > 0 || runtime.activeResolvers.isNotEmpty()) {
                Text(
                    buildString {
                        append("Активных резолверов: ")
                        append(if (runtime.activeResolverCount > 0) runtime.activeResolverCount else runtime.activeResolvers.size)
                        if (runtime.standbyResolvers.isNotEmpty()) append(" · в запасе: ${runtime.standbyResolvers.size}")
                        if (runtime.transportSummary.isNotBlank()) append(" · ${runtime.transportSummary.uppercase()}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val message = when {
            routerError && routerMessage.isNotBlank() -> routerMessage
            coreRunning && runtime.hasProgress -> runtime.phaseLabel + if (runtime.valid > 0) " · рабочих ${runtime.valid}" else ""
            else -> ""
        }
        if (message.isNotBlank()) {
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = if (routerError) colors.error else colors.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppSecondaryButton(
                text = "Профили",
                onClick = onOpenProfiles,
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.FolderOpen,
            )
            AppPrimaryButton(
                text = when {
                    coreRunning -> "Отмена"
                    cooldown > 0 -> "Подождите $cooldown с"
                    else -> "Подключить"
                },
                onClick = { if (coreRunning) onDisconnect() else onConnect() },
                modifier = Modifier.weight(1f),
                enabled = coreRunning || cooldown == 0,
                icon = if (coreRunning) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
                containerColor = if (coreRunning) colors.error else colors.primary,
                contentColor = if (coreRunning) colors.onError else colors.onPrimary,
            )
        }
    }
}

@Composable
private fun DnsMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
