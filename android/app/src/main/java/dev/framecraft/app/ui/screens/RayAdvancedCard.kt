package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.xray.RayBalancerState
import dev.framecraft.app.xray.RayConfig

@Composable
internal fun OptionChips(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        options.forEach { (key, label) ->
            ProtocolChip(
                label = label,
                selected = selected == key,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(key) },
            )
        }
    }
}

@Composable
private fun CommitField(
    label: String,
    value: String,
    enabled: Boolean,
    placeholder: String = "",
    onCommit: (String) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppSecondaryButton(
            text = "Сохранить",
            onClick = { onCommit(text) },
            enabled = enabled && text != value,
            height = 36.dp,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
internal fun RayAdvancedCard(
    settings: AppSettings,
    enabled: Boolean,
    onTlsFragment: (Boolean) -> Unit,
    onBlockQuic: (Boolean) -> Unit,
    onCdnEdges: (String) -> Unit,
    onAutoExpected: (Int) -> Unit,
    onAutoTolerance: (Int) -> Unit,
    onAutoInterval: (Int) -> Unit,
    onUserAgent: (String) -> Unit,
    onHwid: (Boolean) -> Unit,
    onHwidId: (String) -> Unit,
    onNewHwid: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val balancer = RayConfig.normalizeBalancer(settings.rayBalancer)
    val protection = RayConfig.normalizeProtection(settings.rayProtection)
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Дополнительно", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        SwitchRow(
            title = "TLS-фрагментация (sing-box)",
            checked = settings.rayTlsFragment,
            enabled = enabled,
            onChange = onTlsFragment,
        )
        SwitchRow(
            title = "Блокировать QUIC (UDP 443)",
            checked = settings.rayBlockQuic,
            enabled = enabled,
            onChange = onBlockQuic,
        )
        if (balancer == RayConfig.BALANCER_AUTO) {
            OptionChips(
                title = "Держать рабочих узлов (keep-top)",
                options = listOf("1" to "1", "3" to "3", "5" to "5", "8" to "8"),
                selected = settings.rayAutoExpected.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onAutoExpected) },
            )
            OptionChips(
                title = "Допуск задержки",
                options = listOf("100" to "100 мс", "300" to "300 мс", "600" to "600 мс", "1000" to "1 с"),
                selected = settings.rayAutoTolerance.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onAutoTolerance) },
            )
            OptionChips(
                title = "Интервал проверки",
                options = listOf("30" to "30 с", "60" to "60 с", "120" to "2 мин", "300" to "5 мин"),
                selected = settings.rayAutoIntervalSec.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onAutoInterval) },
            )
        }
        if (protection == RayConfig.PROTECT_CDN) {
            CommitField(
                label = "Свои edge-адреса Cloudflare (через запятую)",
                value = settings.rayCdnEdges,
                enabled = enabled,
                placeholder = "104.21.70.21, 104.21.33.59",
                onCommit = onCdnEdges,
            )
            Text(
                "Пусто — встроенный набор адресов Cloudflare.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Text("Загрузка подписок", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        CommitField(
            label = "User-Agent подписок",
            value = settings.rayUserAgent,
            enabled = enabled,
            placeholder = "FrameCraft/Ray",
            onCommit = onUserAgent,
        )
        SwitchRow(
            title = "HWID-заголовки",
            checked = settings.rayHwid,
            enabled = enabled,
            onChange = onHwid,
        )
        if (settings.rayHwid) {
            CommitField(
                label = "HWID",
                value = settings.rayHwidId,
                enabled = enabled,
                onCommit = onHwidId,
                trailing = {
                    AppSecondaryButton(
                        text = "Новый",
                        onClick = onNewHwid,
                        enabled = enabled,
                        height = 36.dp,
                    )
                },
            )
        }
    }
}

@Composable
internal fun RayBalancerMembersCard(state: RayBalancerState) {
    if (state.total <= 0 && state.members.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val members = state.members.values.sortedWith(
        compareByDescending<dev.framecraft.app.xray.RayMemberState> { it.selected }
            .thenBy { if (it.averageMs > 0) it.averageMs else Int.MAX_VALUE }
            .thenBy { it.tag },
    ).take(12)
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Балансер · узлы ${state.alive}/${state.total}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
        )
        if (members.isEmpty()) {
            Text("Ожидание метрик узлов…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        members.forEach { member ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    member.tag,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (member.selected) colors.primary else colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    when {
                        member.error.isNotBlank() -> member.error
                        member.state.isNotBlank() -> member.state
                        else -> "—"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (member.error.isNotBlank()) colors.error else colors.onSurfaceVariant,
                )
                Text(
                    if (member.averageMs > 0) "${member.averageMs} мс" else "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (state.members.size > members.size) {
            Text(
                "Показано ${members.size} из ${state.members.size}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
