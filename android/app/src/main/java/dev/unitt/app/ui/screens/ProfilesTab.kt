package dev.unitt.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.AppViewModel
import dev.unitt.app.data.Profile
import dev.unitt.app.data.bridgeLabel
import dev.unitt.app.ui.components.AppSectionCard
import dev.unitt.app.ui.components.Pill
import dev.unitt.app.ui.theme.UnittColors

@Composable
fun ProfilesTab(
    vm: AppViewModel,
    onAddLink: () -> Unit,
    onCreateNew: () -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (Profile) -> Unit,
    onApplied: () -> Unit,
    @Suppress("UNUSED_PARAMETER") initialSection: Int = 0,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val pings by vm.pings.collectAsStateWithLifecycle()
    val pinging by vm.pinging.collectAsStateWithLifecycle()

    var showMenu by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Profile?>(null) }
    var pendingGroupDelete by remember { mutableStateOf<String?>(null) }
    var renameGroup by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(setOf<String>()) }

    val vpn = cfg.profiles.filter { it.torBridgeGroup.isBlank() }
    val groups = cfg.profiles.filter { it.torBridgeGroup.isNotBlank() }
        .groupBy { it.torBridgeGroup }
        .toSortedMap()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Профили",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${vpn.size} VPN · ${groups.size} групп мостов",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { vm.autoPickBestProfile() }) {
                    Icon(
                        Icons.Rounded.NetworkCheck,
                        contentDescription = "Выбрать лучший по пингу",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Действия", tint = MaterialTheme.colorScheme.primary)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Импорт ссылки / подписки") },
                            onClick = { showMenu = false; onAddLink() },
                        )
                        DropdownMenuItem(
                            text = { Text("Создать профиль вручную") },
                            onClick = { showMenu = false; onCreateNew() },
                        )
                        DropdownMenuItem(
                            text = { Text("Создать группу мостов") },
                            onClick = { showMenu = false; showGroupDialog = true },
                        )
                    }
                }
            }

            if (cfg.profiles.isEmpty()) {
                AppSectionCard {
                    Text("Профилей пока нет", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Импортируйте ссылку unitt://, qwdtt://, wdtt://, freeturn://, mrtt://, openflux:// или создайте профиль вручную.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onAddLink, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("Импорт")
                        }
                        OutlinedButton(onClick = onCreateNew, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Text("Создать")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 84.dp),
                ) {
                    if (vpn.isNotEmpty()) {
                        item(key = "vpn-header") { SectionHeader("VPN-профили", vpn.size) }
                        items(vpn, key = { it.id }) { p ->
                            ProfileCard(
                                profile = p,
                                isActive = isActive(cfg.activeId, cfg.profiles, p),
                                pingText = pings[p.id],
                                isPinging = pinging.contains(p.id),
                                onSelect = { select(vm, p, onApplied) },
                                onPing = { vm.pingProfile(p) },
                                onEdit = { onEdit(p) },
                                onExport = { onExport(p) },
                                onDuplicate = {
                                    vm.saveProfile(p.copy(id = java.util.UUID.randomUUID().toString(), name = "${p.name.ifBlank { p.server.host }} (копия)"))
                                },
                                onDelete = { pendingDelete = p },
                            )
                        }
                    }
                    groups.forEach { (group, list) ->
                        item(key = "group-$group") {
                            GroupHeader(
                                name = group,
                                count = list.size,
                                expanded = group in expanded,
                                onToggle = {
                                    expanded = if (group in expanded) expanded - group else expanded + group
                                },
                                onRename = { renameGroup = group },
                                onDelete = { pendingGroupDelete = group },
                            )
                        }
                        if (group in expanded) {
                            items(list, key = { it.id }) { p ->
                                ProfileCard(
                                    profile = p,
                                    isActive = isActive(cfg.activeId, cfg.profiles, p),
                                    pingText = pings[p.id],
                                    isPinging = pinging.contains(p.id),
                                    onSelect = { select(vm, p, onApplied) },
                                    onPing = null,
                                    onEdit = { onEdit(p) },
                                    onExport = { onExport(p) },
                                    onDuplicate = null,
                                    onDelete = { pendingDelete = p },
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onAddLink,
            shape = RoundedCornerShape(18.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Добавить профиль")
        }
    }

    pendingDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить профиль?") },
            text = { Text(p.name.ifBlank { p.server.host.ifBlank { "Мост" } }) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteProfile(p.id)
                    pendingDelete = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена") } },
        )
    }

    pendingGroupDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { pendingGroupDelete = null },
            title = { Text("Удалить группу «$group»?") },
            text = { Text("Будут удалены все профили-мосты этой группы.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeBridgeGroup(group)
                    pendingGroupDelete = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { pendingGroupDelete = null }) { Text("Отмена") } },
        )
    }

    renameGroup?.let { group ->
        var name by remember(group) { mutableStateOf(group) }
        AlertDialog(
            onDismissRequest = { renameGroup = null },
            title = { Text("Переименовать группу") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Название") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameBridgeGroup(group, name)
                    renameGroup = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renameGroup = null }) { Text("Отмена") } },
        )
    }

    if (showGroupDialog) {
        var name by remember { mutableStateOf("") }
        var bridges by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showGroupDialog = false },
            title = { Text("Новая группа мостов") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("Название группы") },
                    )
                    OutlinedTextField(
                        value = bridges,
                        onValueChange = { bridges = it },
                        minLines = 5,
                        label = { Text("Мосты, по одному в строке") },
                        modifier = Modifier.height(170.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.addBridgeGroup(name, bridges.lines())
                    showGroupDialog = false
                }) { Text("Добавить") }
            },
            dismissButton = { TextButton(onClick = { showGroupDialog = false }) { Text("Отмена") } },
        )
    }
}

private fun isActive(activeId: String, all: List<Profile>, p: Profile): Boolean =
    activeId == p.id || (activeId.isBlank() && all.firstOrNull()?.id == p.id)

private fun select(vm: AppViewModel, p: Profile, onApplied: () -> Unit) {
    vm.setActive(p.id)
    vm.notify("Выбран профиль «${p.name.ifBlank { p.server.host }}»")
    onApplied()
}
