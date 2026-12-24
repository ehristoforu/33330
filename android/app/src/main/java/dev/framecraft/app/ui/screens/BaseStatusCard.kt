package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import dev.framecraft.app.tunnel.BaseEngineStats
import dev.framecraft.app.tunnel.TelemetryState
import dev.framecraft.app.ui.components.AppSectionCard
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
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Base",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (stats.version.isNotBlank()) "v${stats.version}" else "активен",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusLine("Соединения", "${stats.activeTcp} акт. · ${stats.totalTcp} TCP · UDP ${stats.totalUdp}")
        StatusLine("Трафик", "↓ ${formatBaseBytes(stats.rxBytes)} · ↑ ${formatBaseBytes(stats.txBytes)}")
        val dns = buildList {
            if (stats.dohQueries > 0) add("DoH ${stats.dohQueries}")
            if (stats.dnsFallback > 0) add("резерв ${stats.dnsFallback}")
            if (stats.smartSynths > 0) add("Smart ${stats.smartSynths}")
            if (stats.diverseDns > 0) add("diverse ${stats.diverseDns}")
            if (stats.aiProxyDead > 0) add("AI-dead ${stats.aiProxyDead}")
            if (stats.dohFails + stats.dnsFails > 0) add("ошибок ${stats.dohFails + stats.dnsFails}")
        }
        if (dns.isNotEmpty()) StatusLine("DNS", dns.joinToString(" · "))
        val network = buildList {
            if (stats.quicDropped > 0) add("QUIC ${stats.quicDropped}")
            if (stats.cascadeFails > 0) add("сбои ${stats.cascadeFails}")
            if (stats.throttled16Kb > 0) add("16KB ${stats.throttled16Kb}")
            if (stats.zeroEof > 0) add("zero-EOF ${stats.zeroEof}")
            if (stats.dnsFiltered > 0) add("IP-фильтр ${stats.dnsFiltered}")
            if (stats.observedGgc > 0) add("GGC ${stats.observedGgc}")
        }
        if (network.isNotEmpty()) StatusLine("Сеть", network.joinToString(" · "))
        BaseGroupsLine(stats)
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.32f),
        )
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.68f),
        )
    }
}

@Composable
private fun BaseGroupsLine(stats: BaseEngineStats) {
    val top = stats.groups.filter { it.calls > 0 }.sortedByDescending { it.calls }.take(3)
    if (stats.hostCacheHits > 0 || stats.autoTtlHits > 0) {
        Text(
            "кэш хостов ${stats.hostCacheHits}/${stats.hostCacheCount} · AutoTTL ${stats.autoTtlHits}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
