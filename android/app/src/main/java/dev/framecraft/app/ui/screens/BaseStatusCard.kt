package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.tunnel.BaseEngineStats
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.util.Locale

internal fun formatBaseBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f ГБ", safe / (1024.0 * 1024.0 * 1024.0))
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f МБ", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.US, "%.1f КБ", safe / 1024.0)
        else -> "$safe Б"
    }
}

@Composable
fun BaseStatusCard(
    telemetry: TelemetryState,
    modifier: Modifier = Modifier,
) {
    val stats = telemetry.base ?: return
    AppSectionCard(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "Движок Base",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (stats.version.isNotBlank()) "v${stats.version}" else "активен",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile(
                title = "Соединения",
                value = "${stats.activeTcp} акт. · ${stats.totalTcp} TCP",
                detail = "UDP пакетов ${stats.totalUdp}",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                title = "Трафик",
                value = "↓ ${formatBaseBytes(stats.rxBytes)} ↑ ${formatBaseBytes(stats.txBytes)}",
                detail = "↓ ${formatRate(telemetry.downBps)} ↑ ${formatRate(telemetry.upBps)}",
                color = FrameCraftColors.connected,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile(
                title = "DNS",
                value = "DoH ${stats.dohQueries} · резерв ${stats.dnsFallback}",
                detail = "ошибок ${stats.dohFails + stats.dnsFails} · YouTube ${stats.youtubeDns}",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                title = "DPI и QUIC",
                value = "сбои ${stats.cascadeFails} · QUIC ${stats.quicDropped}",
                detail = "фильтр IP ${stats.dnsFiltered} · подавлено ${stats.dnsSuppressed}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        BaseGroupsLine(stats)
    }
}

@Composable
private fun BaseGroupsLine(stats: BaseEngineStats) {
    val top = stats.groups.filter { it.calls > 0 }.sortedByDescending { it.calls }.take(3)
    val cacheLine = "кэш хостов ${stats.hostCacheHits}/${stats.hostCacheCount} · AutoTTL ${stats.autoTtlHits}"
    Text(
        cacheLine,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (top.isNotEmpty()) {
        Text(
            top.joinToString(" · ") { g ->
                val label = if (g.comment.isNotBlank()) " #${g.id} ${g.comment}" else " #${g.id}"
                "$label: ${g.calls}/${g.fails}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatTile(
    title: String,
    value: String,
    detail: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = color)
            Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
