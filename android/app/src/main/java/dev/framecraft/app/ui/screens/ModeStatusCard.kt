package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun ModeStatusCard(
    telemetry: TelemetryState,
    modifier: Modifier = Modifier,
) {
    val mode = telemetry.mode ?: return
    AppSectionCard(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Движок ${mode.mode}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (mode.healthy) "активен" else "ожидание",
                style = MaterialTheme.typography.labelSmall,
                color = if (mode.healthy) FrameCraftColors.connected else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "↓ ${formatBaseBytes(mode.rxBytes)} · ↑ ${formatBaseBytes(mode.txBytes)} · ↓ ${formatRate(telemetry.downBps)} · ↑ ${formatRate(telemetry.upBps)}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        mode.lines.forEach { line ->
            Text(
                line,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
