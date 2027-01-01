package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.buildBridgeGroups
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun BridgeGroupsList(
    cfg: AppConfig,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    onRenameGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onSelect: (Profile) -> Unit,
    onEdit: (Profile) -> Unit,
    onDeleteProfile: (Profile) -> Unit,
    pings: Map<String, String>,
    pinging: Set<String>,
    onPingProfile: (Profile) -> Unit,
    onRefreshAuto: () -> Unit,
    onClearAuto: () -> Unit,
) {
    val groups = remember(cfg) { buildBridgeGroups(cfg) }
    if (groups.isEmpty()) {
        Text(
            UiText.get(R.string.ui_mostov_poka_net_sozdayte_gruppu_i_dobavte_stroki),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        groups.forEach { group ->
            item(key = "bg-${group.name}") {
                GroupHeader(
                    name = group.name,
                    count = group.count,
                    expanded = group.name in expanded,
                    onToggle = { onToggle(group.name) },
                    onRename = if (group.isAuto) null else ({ onRenameGroup(group.name) }),
                    onDelete = if (group.isAuto) null else ({ onDeleteGroup(group.name) }),
                )
            }
            if (group.name in expanded) {
                if (group.isAuto) {
                    item(key = "bg-auto-actions-${group.name}") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppSecondaryButton(
                                text = UiText.get(R.string.ui_obnovit),
                                onClick = onRefreshAuto,
                                modifier = Modifier.weight(1f),
                            )
                            AppSecondaryButton(
                                text = UiText.get(R.string.ui_ochistit),
                                onClick = onClearAuto,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                items(group.profiles, key = { it.id }) { p ->
                    BridgeRow(
                        profile = p,
                        isActive = cfg.activeId == p.id,
                        pingText = pings[p.id],
                        isPinging = pinging.contains(p.id),
                        onSelect = { onSelect(p) },
                        onPing = { onPingProfile(p) },
                        onEdit = { onEdit(p) },
                        onDelete = { onDeleteProfile(p) },
                    )
                }
                if (group.profiles.isEmpty() && !group.isAuto) {
                    item(key = "bg-legacy-${group.name}") {
                        Text(
                            UiText.get(R.string.ui_nabor_ne_razlozhen_na_profili_dobavte_ego_zanovo),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
