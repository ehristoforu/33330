package dev.framecraft.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.theme.AppShapes

private sealed class ServerRoute {
    object List : ServerRoute()
    object NewServer : ServerRoute()
    data class Group(val groupId: String) : ServerRoute()
    data class Overview(val hostId: String) : ServerRoute()
    data class Clients(val hostId: String) : ServerRoute()
    data class Deploy(val hostId: String?, val kind: String) : ServerRoute()
}

private val ServerRouteSaver = Saver<ServerRoute, List<String>>(
    save = {
        when (it) {
            is ServerRoute.List -> listOf("list")
            is ServerRoute.NewServer -> listOf("new")
            is ServerRoute.Group -> listOf("group", it.groupId)
            is ServerRoute.Overview -> listOf("overview", it.hostId)
            is ServerRoute.Clients -> listOf("clients", it.hostId)
            is ServerRoute.Deploy -> listOf("deploy", it.hostId.orEmpty(), it.kind)
        }
    },
    restore = {
        when (it.getOrNull(0)) {
            "new" -> ServerRoute.NewServer
            "group" -> ServerRoute.Group(it.getOrElse(1) { "" })
            "overview" -> ServerRoute.Overview(it.getOrElse(1) { "" })
            "clients" -> ServerRoute.Clients(it.getOrElse(1) { "" })
            "deploy" -> ServerRoute.Deploy(it.getOrNull(1)?.ifEmpty { null }, it.getOrElse(2) { DeployKinds.QWDTT })
            else -> ServerRoute.List
        }
    },
)

@Composable
fun ServersTab(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    var route by rememberSaveable(stateSaver = ServerRouteSaver) { mutableStateOf<ServerRoute>(ServerRoute.List) }

    BackHandler(enabled = route !is ServerRoute.List) {
        route = when (val r = route) {
            is ServerRoute.NewServer -> ServerRoute.List
            is ServerRoute.Group -> ServerRoute.List
            is ServerRoute.Clients -> ServerRoute.Overview(r.hostId)
            is ServerRoute.Deploy -> r.hostId?.let { ServerRoute.Overview(it) } ?: ServerRoute.List
            is ServerRoute.Overview -> {
                val h = cfg.managedHosts.firstOrNull { it.id == r.hostId }
                if (h != null && h.groupId.isNotBlank()) ServerRoute.Group(h.groupId) else ServerRoute.List
            }
            is ServerRoute.List -> ServerRoute.List
        }
    }

    Crossfade(targetState = route, label = "servers_route") { current ->
        when (current) {
            is ServerRoute.List -> ServerListScreen(
                hosts = cfg.managedHosts,
                onOpen = { host ->
                    route = if (host.groupId.isNotBlank()) ServerRoute.Group(host.groupId) else ServerRoute.Overview(host.id)
                },
                onAdd = { route = ServerRoute.NewServer },
            )
            is ServerRoute.NewServer -> ServerCreateScreen(
                vm = vm,
                onBack = { route = ServerRoute.List },
                onCreated = { groupId -> route = ServerRoute.Group(groupId) },
            )
            is ServerRoute.Group -> {
                val members = cfg.managedHosts.filter { it.groupId == current.groupId }
                if (members.isEmpty()) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    ServerGroupOverviewScreen(
                        vm = vm,
                        groupId = current.groupId,
                        members = members,
                        onBack = { route = ServerRoute.List },
                        onOpenHost = { id -> route = ServerRoute.Overview(id) },
                        onDeploy = { id ->
                            val h = members.firstOrNull { it.id == id }
                            if (h != null) route = ServerRoute.Deploy(h.id, h.kind)
                        },
                        onClients = { id -> route = ServerRoute.Clients(id) },
                    )
                }
            }
            is ServerRoute.Overview -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    ServerOverviewScreen(
                        vm = vm,
                        host = host,
                        onBack = {
                            route = if (host.groupId.isNotBlank()) ServerRoute.Group(host.groupId) else ServerRoute.List
                        },
                        onOpenClients = { route = ServerRoute.Clients(host.id) },
                        onDeploy = { route = ServerRoute.Deploy(host.id, host.kind) },
                    )
                }
            }
            is ServerRoute.Clients -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    val siblings = if (host.groupId.isNotBlank()) cfg.managedHosts.filter { it.groupId == host.groupId } else emptyList()
                    ServerClientsScreen(
                        vm = vm,
                        initialHost = host,
                        siblings = siblings,
                        onBack = { route = ServerRoute.Overview(host.id) },
                    )
                }
            }
            is ServerRoute.Deploy -> {
                val existing = current.hostId?.let { id -> cfg.managedHosts.firstOrNull { it.id == id } }
                ServerDeployScreen(
                    vm = vm,
                    initial = existing ?: DeployKinds.defaults(current.kind),
                    isNew = existing == null,
                    onBack = { route = existing?.let { ServerRoute.Overview(it.id) } ?: ServerRoute.List },
                    onInstalled = { id -> route = ServerRoute.Overview(id) },
                )
            }
        }
    }
}

@Composable
private fun ServerListScreen(
    hosts: List<ManagedHost>,
    onOpen: (ManagedHost) -> Unit,
    onAdd: () -> Unit,
) {
    val groups = hosts.groupBy { it.groupId.ifBlank { "legacy:${it.id}" } }.values.toList()
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = "Серверы",
            subtitle = "Один VPS, несколько протоколов и ключи",
        ) {
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить сервер", tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (hosts.isEmpty()) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Серверы в одном месте", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    "qWDTT, CSQTT, WDTT Plus, MRTT, FreeTurn, OpenFlux, OpenFlux Key и olRTC: несколько протоколов на одном VPS, установка по SSH и управление ключами",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppPrimaryButton(
                    text = "Развернуть VPS",
                    onClick = onAdd,
                    icon = Icons.Filled.CloudUpload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                items(groups, key = { it.first().groupId.ifBlank { it.first().id } }) { group ->
                    val lead = group.first()
                    val multi = lead.groupId.isNotBlank()
                    val info = DeployKinds.info(lead.kind)
                    val title = if (multi) lead.groupName.ifBlank { lead.host } else lead.name.ifBlank { lead.host }
                    val installedCount = group.count { DeployKinds.isInstalled(it) }
                    val badge = if (multi) "$installedCount/${group.size}" else info.badge
                    val subtitle = if (multi) group.joinToString(" · ") { DeployKinds.info(it.kind).title }
                    else "${info.title} · ${lead.sshUser}@${lead.host}:${lead.sshPort}"
                    AppSectionCard(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { onOpen(lead) },
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = AppShapes.md,
                                color = if (multi && installedCount == 0) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (multi && installedCount == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!multi && lead.version.isNotBlank()) {
                                Surface(shape = AppShapes.md, color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Text(
                                        text = "v${lead.version}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        val status = if (multi) {
                            "${lead.sshUser}@${lead.host}:${lead.sshPort} · установлено $installedCount из ${group.size}"
                        } else {
                            val installed = if (DeployKinds.isInstalled(lead)) "установлен" else "не установлен"
                            val ports = if (lead.kind == DeployKinds.OLCRTC) "" else " · порт ${DeployKinds.port(lead, "peerPort")} · admin ${DeployKinds.port(lead, "adminPort")}"
                            installed + ports
                        }
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (multi && installedCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerOverviewScreen(
    vm: AppViewModel,
    host: ManagedHost,
    onBack: () -> Unit,
    onOpenClients: () -> Unit,
    onDeploy: () -> Unit,
) {
    val ctx = LocalContext.current
    val deployState by vm.deployState.collectAsStateWithLifecycle()
    val adminBusy by vm.adminBusy.collectAsStateWithLifecycle()
    val adminError by vm.adminError.collectAsStateWithLifecycle()
    val clients by vm.adminClients.collectAsStateWithLifecycle()
    var showLogs by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    val kindInfo = DeployKinds.info(host.kind)
    val runningHere = deployState.running && deployState.serverId == host.id
    val panel = DeployAdmin.panelInfo(host)
    val installed = DeployKinds.isInstalled(host)

    LaunchedEffect(host.id, host.installed) {
        if (DeployAdmin.available(host)) vm.refreshServerClients(host)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = host.name.ifBlank { host.host }, onBack = onBack) {
            if (DeployAdmin.available(host)) IconButton(onClick = { vm.refreshServerClients(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
            }
        }

        if (runningHere) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Выполняется: ${deployState.step}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text("${deployState.percent}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { vm.cancelDeploy() }) { Text("Остановить", color = MaterialTheme.colorScheme.error) }
                }
                LinearProgressIndicator(progress = { deployState.percent / 100f }, modifier = Modifier.fillMaxWidth())
                Text(
                    deployState.logs.takeLast(2400),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(kindInfo.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(kindInfo.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = AppShapes.md, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(kindInfo.badge, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                }
            }
            Text("VPS: ${host.sshUser}@${host.host}:${host.sshPort}", style = MaterialTheme.typography.bodySmall)
            Text(if (installed) "Статус: установлен" else "Статус: не установлен", style = MaterialTheme.typography.bodySmall, color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (host.version.isNotBlank()) Text("Версия: ${host.version}", style = MaterialTheme.typography.bodySmall)
            if (host.hostPin.isNotBlank()) Text("SSH pin: ${host.hostPin.take(28)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!adminError.isNullOrBlank()) Text(adminError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (adminBusy) Text("Загрузка данных сервера…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val link = host.profileLink.ifBlank { deployState.config.takeIf { deployState.serverId == host.id } ?: "" }
        if (link.isNotBlank()) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ссылка профиля", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Surface(shape = AppShapes.lg, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                    Text(link, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(text = "Копировать", onClick = { copyText(ctx, link, "Ссылка скопирована") }, icon = Icons.Filled.ContentCopy, modifier = Modifier.weight(1f))
                    AppSecondaryButton(text = "QR-код", onClick = { qrPayload = link }, icon = Icons.Filled.QrCode2, modifier = Modifier.weight(1f))
                }
                AppPrimaryButton(text = "Добавить профиль в приложение", onClick = { if (vm.addFromLink(link)) vm.notify("Профиль добавлен") }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (panel != null) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(panel.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(panel.url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (panel.login.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Логин: ${panel.login}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { copyText(ctx, panel.login, "Логин скопирован") }) { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) }
                }
                if (panel.password.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Пароль: ${panel.password.take(24)}${if (panel.password.length > 24) "…" else ""}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { copyText(ctx, panel.password, if (panel.notes.contains("Bearer")) "Токен скопирован" else "Пароль скопирован") }) { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) }
                }
                if (panel.notes.isNotBlank()) Text(panel.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(text = "Копировать URL", onClick = { copyText(ctx, panel.url, "URL скопирован") }, modifier = Modifier.weight(1f))
                    if (DeployAdmin.available(host) || host.kind == DeployKinds.CSQTT) {
                        AppPrimaryButton(text = "Клиенты", onClick = onOpenClients, icon = Icons.Filled.People, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (panel == null && (DeployAdmin.available(host) || host.kind == DeployKinds.CSQTT)) {
            AppSectionCard {
                AppPrimaryButton(text = "Клиенты и ключи (${clients.size})", onClick = onOpenClients, icon = Icons.Filled.People, modifier = Modifier.fillMaxWidth())
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppSecondaryButton(
                text = if (showLogs) "Свернуть журнал" else "Журнал последнего деплоя",
                onClick = { showLogs = !showLogs },
                icon = Icons.Filled.Refresh,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showLogs) {
                Text(
                    deployState.logs.takeLast(4000).ifBlank { "Журнал пока пуст" },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            AppPrimaryButton(text = "Установить / обновить по SSH", onClick = onDeploy, icon = Icons.Filled.CloudUpload, modifier = Modifier.fillMaxWidth())
            if (installed) {
                AppSecondaryButton(text = "Удалить с VPS", onClick = { confirmUninstall = true }, toneError = true, modifier = Modifier.fillMaxWidth())
            }
            AppSecondaryButton(text = "Удалить сервер из списка", onClick = { confirmDelete = true }, icon = Icons.Filled.Delete, toneError = true, modifier = Modifier.fillMaxWidth())
        }
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text("Удалить сервер на VPS?") },
            text = { Text("Будет остановлен и удалён сервер ${kindInfo.title} по SSH. Действие выполнится через подключение к VPS.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    vm.deployServer(host, uninstall = true)
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmUninstall = false }) { Text("Отмена") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить сервер?") },
            text = { Text("Запись «${host.name.ifBlank { host.host }}» будет удалена из приложения (на VPS ничего не изменится).") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteHost(host.id)
                    onBack()
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }
    qrPayload?.let { payload ->
        QrCodeDialog(
            title = host.name.ifBlank { "Профиль" },
            payload = payload,
            onCopy = { copyText(ctx, payload, "Ссылка скопирована") },
            onDismiss = { qrPayload = null },
        )
    }
}
