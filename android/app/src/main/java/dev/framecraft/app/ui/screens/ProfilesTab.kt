package dev.framecraft.app.ui.screens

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
fun ProfilesTab(
    vm: AppViewModel,
    onAddLink: () -> Unit,
    onCreateNew: () -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (Profile) -> Unit,
    onApplied: () -> Unit,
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

    val mode = cfg.settings.netMode
    val bridgesMode = mode == "tor"
    val dnsMode = mode == "dns"
    val tunnelMode = !bridgesMode && !dnsMode && mode != "base"
    val ctx = LocalContext.current
    val visibleProfiles = when {
        dnsMode -> cfg.profiles.filter { it.compatibleWithMode("dns") }
        tunnelMode -> cfg.profiles.filter { it.compatibleWithMode("tunnel") }
        else -> emptyList()
    }
    val torProfiles = cfg.profiles.filter { it.compatibleWithMode("tor") }
    val torGroupCount = torProfiles.map { it.torBridgeGroup }.filter { it.isNotBlank() }.distinct().size
    val subtitle = when {
        bridgesMode -> "${torProfiles.size} мостов · $torGroupCount групп"
        dnsMode -> "${visibleProfiles.size} DNS-профилей"
        else -> "${visibleProfiles.size} профилей"
    }
    val shownActiveId = cfg.activeId.takeIf { id -> visibleProfiles.any { it.id == id } }
        ?: visibleProfiles.firstOrNull()?.id.orEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = {
                    if (bridgesMode) vm.refreshAutoBridges(ctx) else vm.autoPickBestProfile()
                }) {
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
                            text = { Text(if (dnsMode) "Импорт DNS-ключа / подписки" else "Импорт ссылки / подписки") },
                            onClick = { showMenu = false; onAddLink() },
                        )
                        if (tunnelMode) {
                            DropdownMenuItem(
                                text = { Text("Создать профиль вручную") },
                                onClick = { showMenu = false; onCreateNew() },
                            )
                        }
                        if (bridgesMode) {
                            DropdownMenuItem(
                                text = { Text("Создать группу мостов") },
                                onClick = { showMenu = false; showGroupDialog = true },
                            )
                        }
                    }
                }
            }

            if (bridgesMode) {
                BridgeGroupsList(
                    cfg = cfg,
                    expanded = expanded,
                    onToggle = { g -> expanded = if (g in expanded) expanded - g else expanded + g },
                    onRenameGroup = { renameGroup = it },
                    onDeleteGroup = { pendingGroupDelete = it },
                    onSelect = { p -> select(vm, p, onApplied) },
                    onEdit = onEdit,
                    onDeleteProfile = { pendingDelete = it },
                    pings = pings,
                    pinging = pinging,
                    onPingProfile = { vm.pingBridge(it) },
                    onRefreshAuto = { vm.refreshAutoBridges(ctx) },
                    onClearAuto = { vm.clearAutoBridges() },
                )
            } else if (visibleProfiles.isEmpty()) {
                AppSectionCard {
                    Text(
                        if (dnsMode) "DNS-профилей пока нет" else "Профилей пока нет",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (dnsMode) "Импортируйте DNS-ключ" else "Импортируйте ссылку или создайте профиль",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    dev.framecraft.app.ui.components.HintText(
                        if (dnsMode) "stormdns://, cottendns://, slipnet://, dnst://, masterdns://, soar://"
                        else "fctt://, qwdtt://, csqtt://, mrtt://, olcrtc://, openflux://, freeturn://, sstp://, aivpn://, tots://, jorey://, TURN"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onAddLink,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) { Text("Импорт", fontWeight = FontWeight.SemiBold) }
                        if (tunnelMode) {
                            OutlinedButton(
                                onClick = onCreateNew,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(46.dp),
                            ) { Text("Создать", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 84.dp),
                ) {
                    item(key = "vpn-header") {
                        SectionHeader(if (dnsMode) "DNS-профили" else "Профили", visibleProfiles.size)
                    }
                    items(visibleProfiles, key = { it.id }) { p ->
                        ProfileCard(
                            profile = p,
                            isActive = isActive(shownActiveId, visibleProfiles, p),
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
            }
        }

        FloatingActionButton(
            onClick = { if (bridgesMode) showGroupDialog = true else onAddLink() },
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
