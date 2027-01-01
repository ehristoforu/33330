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
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.xray.RayBalancerState

@Composable
internal fun OptionChips(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var text by remember(value) { mutableStateOf(value) }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            placeholder = { if (placeholder.isNotBlank()) Text(placeholder) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_sohranit),
                onClick = { onCommit(text) },
                enabled = enabled && text != value,
                height = 36.dp,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
    }
}

@Composable
internal fun RayTransportOptions(
    settings: AppSettings,
    enabled: Boolean,
    onTlsFragment: (Boolean) -> Unit,
    onBlockQuic: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SwitchRow(
            title = UiText.get(R.string.ui_razbienie_tls),
            checked = settings.rayTlsFragment,
            enabled = enabled,
            onChange = onTlsFragment,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_zapretit_quic_udp_443),
            checked = settings.rayBlockQuic,
            enabled = enabled,
            onChange = onBlockQuic,
        )
    }
}

@Composable
internal fun RaySubscriptionOptions(
    settings: AppSettings,
    enabled: Boolean,
    showCdnEdges: Boolean,
    onCdnEdges: (String) -> Unit,
    onUserAgent: (String) -> Unit,
    onHwid: (Boolean) -> Unit,
    onHwidId: (String) -> Unit,
    onNewHwid: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showCdnEdges) {
            CommitField(
                label = UiText.get(R.string.ui_edge_adresa_cloudflare_cherez_zapyatuyu),
                value = settings.rayCdnEdges,
                enabled = enabled,
                placeholder = "104.21.70.21, 104.21.33.59",
                onCommit = onCdnEdges,
            )
        }
        CommitField(
            label = UiText.get(R.string.ui_user_agent_podpisok),
            value = settings.rayUserAgent,
            enabled = enabled,
            placeholder = "FrameCraft/Ray",
            onCommit = onUserAgent,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_hwid_zagolovki),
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
                        text = UiText.get(R.string.ui_novyy),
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
internal fun RayBalancerMembers(state: RayBalancerState) {
    if (state.total <= 0 && state.members.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val members = state.members.values.sortedWith(
        compareByDescending<dev.framecraft.app.xray.RayMemberState> { it.selected }
            .thenBy { if (it.averageMs > 0) it.averageMs else Int.MAX_VALUE }
            .thenBy { it.tag },
    ).take(12)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            UiText.get(R.string.ui_uzly, state.alive, state.total),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        if (members.isEmpty()) {
            Text(UiText.get(R.string.ui_ozhidanie_metrik), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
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
                    if (member.averageMs > 0) UiText.get(R.string.ui_ms, member.averageMs) else "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (state.members.size > members.size) {
            Text(
                UiText.get(R.string.ui_pokazano_iz, members.size, state.members.size),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

internal fun RayBalancerSummary(state: RayBalancerState): String {
    if (state.total <= 0) return ""
    val selected = state.members.values.firstOrNull { it.selected }
    val ms = selected?.averageMs?.takeIf { it > 0 }
    return listOfNotNull(
        UiText.get(R.string.ui_rabochie, state.alive, state.total),
        ms?.let { UiText.get(R.string.ui_ms, it) },
    ).joinToString(" · ")
}
