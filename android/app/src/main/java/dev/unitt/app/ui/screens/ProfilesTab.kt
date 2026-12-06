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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.AppViewModel
import dev.unitt.app.data.Profile
import dev.unitt.app.ui.components.AppSectionCard
import dev.unitt.app.ui.components.ProtocolChip
import dev.unitt.app.ui.theme.UnittColors

@Composable
fun ProfilesTab(
    vm: AppViewModel,
    onAddLink: () -> Unit,
    onCreateNew: () -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (Profile) -> Unit,
    onApplied: () -> Unit,
    initialSection: Int = 0,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val pings by vm.pings.collectAsStateWithLifecycle()
    val pinging by vm.pinging.collectAsStateWithLifecycle()
    var showMenu by remember { mutableStateOf(false) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(initialSection) {
        if (initialSection == 1) section = 1
    }

    if (section == 1) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ProtocolChip("Профили", false, modifier = Modifier.weight(1f)) { section = 0 }
                ProtocolChip("Мосты", true, modifier = Modifier.weight(1f)) { section = 1 }
            }
            BridgeSetsTab(vm)
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ProtocolChip("Профили", true, modifier = Modifier.weight(1f)) { section = 0 }
                ProtocolChip("Мосты", false, modifier = Modifier.weight(1f)) { section = 1 }
            }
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
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "${cfg.profiles.size} конфиг(ов)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    if (cfg.profiles.isNotEmpty()) {
                        IconButton(onClick = { cfg.profiles.forEach { vm.pingProfile(it) } }) {
                            Icon(
                                Icons.Rounded.NetworkCheck,
                                contentDescription = "Проверить все",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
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
                        }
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp),
                ) {
                    items(cfg.profiles, key = { it.id }) { p ->
                        val isActive = cfg.activeId == p.id || (cfg.activeId.isBlank() && cfg.profiles.firstOrNull()?.id == p.id)
                        val pingText = pings[p.id]
                        val isPinging = pinging.contains(p.id)
                        ProfileCard(
                            profile = p,
                            isActive = isActive,
                            pingText = pingText,
                            isPinging = isPinging,
                            onSelect = {
                                vm.setActive(p.id)
                                vm.notify("Выбран профиль «${p.name.ifBlank { p.server.host }}»")
                                onApplied()
                            },
                            onPing = { vm.pingProfile(p) },
                            onEdit = { onEdit(p) },
                            onExport = { onExport(p) },
                            onDuplicate = {
                                vm.saveProfile(p.copy(id = java.util.UUID.randomUUID().toString(), name = "${p.name.ifBlank { p.server.host }} (копия)"))
                            },
                            onDelete = { vm.deleteProfile(p.id) },
                        )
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
}

@Composable
private fun ProfileCard(
    profile: Profile,
    isActive: Boolean,
    pingText: String?,
    isPinging: Boolean,
    onSelect: () -> Unit,
    onPing: () -> Unit,
    onEdit: () -> Unit,
    onExport: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        border = if (isActive) BorderStroke(1.5.dp, colors.primary) else null,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                if (isActive) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Активен",
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name.ifBlank { profile.server.host.ifBlank { "Без имени" } },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (profile.server.host.isBlank()) "сервер не задан"
                        else "${profile.server.host}:${profile.server.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (pingText != null || isPinging) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        isPinging -> colors.surfaceVariant
                        pingText?.startsWith("Ошибка") == true -> colors.errorContainer
                        else -> UnittColors.connected.copy(alpha = 0.16f)
                    },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        if (isPinging) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text(
                                text = pingText.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pingText?.startsWith("Ошибка") == true) colors.onErrorContainer else UnittColors.connected,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BadgePill("${providerLabel(profile.provider)}")
            BadgePill("${carrierLabel(profile.carrier)}")
            if (profile.carrier == "turn" || profile.carrier == "direct") {
                BadgePill("${profile.transport.uppercase()} · ${profile.obfs}")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPing, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.NetworkCheck, contentDescription = "Пинг", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onExport, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Share, contentDescription = "Экспорт / QR", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Дублировать", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = "Изменить", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = colors.error, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
private fun BadgePill(text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
