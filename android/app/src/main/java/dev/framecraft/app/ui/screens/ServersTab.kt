package dev.framecraft.app.ui.screens

import dev.framecraft.app.ui.components.tactileClick

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.rememberScrollState
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.deploy.AccessEntry
import dev.framecraft.app.deploy.BuildInfo
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.theme.FrameCraftColors

private sealed class ServerRoute {
    object List : ServerRoute()
    data class Overview(val hostId: String) : ServerRoute()
    data class Access(val hostId: String) : ServerRoute()
    data class Deploy(val hostId: String?) : ServerRoute()
}

private val ServerRouteSaver = Saver<ServerRoute, kotlin.collections.List<String>>(
    save = {
        when (it) {
            is ServerRoute.List -> listOf("list")
            is ServerRoute.Overview -> listOf("overview", it.hostId)
            is ServerRoute.Access -> listOf("access", it.hostId)
            is ServerRoute.Deploy -> listOf("deploy", it.hostId ?: "")
        }
    },
    restore = {
        when (it.getOrNull(0)) {
            "overview" -> ServerRoute.Overview(it.getOrElse(1) { "" })
            "access" -> ServerRoute.Access(it.getOrElse(1) { "" })
            "deploy" -> ServerRoute.Deploy(it.getOrNull(1)?.ifEmpty { null })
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
            is ServerRoute.Access -> ServerRoute.Overview(r.hostId)
            is ServerRoute.Deploy -> r.hostId?.let { ServerRoute.Overview(it) } ?: ServerRoute.List
            is ServerRoute.Overview -> ServerRoute.List
            is ServerRoute.List -> ServerRoute.List
        }
    }

    Crossfade(targetState = route, label = "servers_route") { current ->
        when (current) {
            is ServerRoute.List -> ServerListScreen(
                hosts = cfg.managedHosts,
                onOpen = { route = ServerRoute.Overview(it) },
                onAdd = { route = ServerRoute.Deploy(null) },
            )
            is ServerRoute.Overview -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    ServerOverviewScreen(
                        vm = vm,
                        host = host,
                        onBack = { route = ServerRoute.List },
                        onOpenAccess = { route = ServerRoute.Access(host.id) },
                        onDeploy = { route = ServerRoute.Deploy(host.id) },
                    )
                }
            }
            is ServerRoute.Access -> {
                val host = cfg.managedHosts.firstOrNull { it.id == current.hostId }
                if (host == null) {
                    LaunchedEffect(Unit) { route = ServerRoute.List }
                } else {
                    AccessListScreen(
                        vm = vm,
                        host = host,
                        onBack = { route = ServerRoute.Overview(host.id) },
                    )
                }
            }
            is ServerRoute.Deploy -> {
                val existing = current.hostId?.let { id -> cfg.managedHosts.firstOrNull { it.id == id } }
                ServerDeployScreen(
                    vm = vm,
                    initial = existing ?: ManagedHost(password = FrameCraftStore.generatePassword()),
                    onBack = { route = existing?.let { ServerRoute.Overview(it.id) } ?: ServerRoute.List },
                )
            }
        }
    }
}

@Composable
private fun ServerListScreen(
    hosts: kotlin.collections.List<ManagedHost>,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = "Серверы",
            subtitle = "Свой VPS и управление сервером",
        ) {
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить сервер", tint = MaterialTheme.colorScheme.primary)
            }
        }

            if (hosts.isEmpty()) {
                AppSectionCard {
                    Text("Свой VPS для FrameCraft", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "SSH-установка серверной части",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HintText("Debian/Ubuntu/Fedora/Arch: загрузка framecraft-server, NAT, systemd и клиентский профиль.")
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
                    items(hosts, key = { it.id }) { h ->
                        AppSectionCard(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.tactileClick { onOpen(h.id) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = h.name.ifBlank { h.host },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${h.sshUser}@${h.host}:${h.sshPort}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (h.version.isNotBlank()) {
                                    Surface(
                                        shape = AppShapes.md,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Text(
                                            text = "v${h.version}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "Порты: ${h.dtlsPort} / raw ${h.rawPort} · Admin :${h.adminPort}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    onOpenAccess: () -> Unit,
    onDeploy: () -> Unit,
) {
    val ctx = LocalContext.current
    val expectedVersion = remember(ctx) { BuildInfo.serverVersion(ctx) }
    val info by vm.serverInfo.collectAsStateWithLifecycle()
    val adminBusy by vm.adminBusy.collectAsStateWithLifecycle()
    val adminError by vm.adminError.collectAsStateWithLifecycle()
    val serverLogs by vm.serverLogs.collectAsStateWithLifecycle()
    var showLogs by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }

    LaunchedEffect(host.id) {
        vm.refreshServerAdmin(host)
        vm.loadServerLogs(host)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(
            title = host.name.ifBlank { host.host },
            onBack = onBack,
        ) {
            IconButton(onClick = { vm.refreshServerAdmin(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Статус сервера", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (adminBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            if (!adminError.isNullOrBlank()) {
                Text(
                    text = adminError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val sInfo = info
            if (sInfo != null) {
                Text("Движок: ${sInfo.engine} v${sInfo.version}", style = MaterialTheme.typography.bodySmall)
                Text("Аптайм: ${formatUptime(sInfo.uptimeSec * 1000L)}", style = MaterialTheme.typography.bodySmall)
                Text("Подсеть: ${sInfo.subnet} · TUN: ${sInfo.tun}", style = MaterialTheme.typography.bodySmall)
                Text("Листенеры: ${sInfo.listen} / raw ${sInfo.rawListen}", style = MaterialTheme.typography.bodySmall)
                Text("Доступы: ${sInfo.accessCount} · Устройства: ${sInfo.deviceCount}", style = MaterialTheme.typography.bodySmall)
                if (sInfo.protocols.isNotEmpty()) {
                    Text("Протоколы: ${sInfo.protocols.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                }
                if (sInfo.methods.isNotEmpty()) {
                    Text("Методы: ${sInfo.methods.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                }
                val outdated = expectedVersion.isNotBlank() && sInfo.version.isNotBlank() &&
                    sInfo.version != expectedVersion
                if (outdated) {
                    Text(
                        "Сервер v${sInfo.version}, приложение ждёт v$expectedVersion",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    AppSecondaryButton(
                        text = "Передеплоить сервер",
                        onClick = onDeploy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (sInfo.capabilities.isNotEmpty() && "probe" !in sInfo.capabilities) {
                    Text(
                        "Сервер не умеет проверку соединения (probe) — обновите его.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                Text("Адрес: ${host.host} (${host.sshUser}@${host.sshPort})", style = MaterialTheme.typography.bodySmall)
                Text("Порты: ${host.dtlsPort} / raw ${host.rawPort}", style = MaterialTheme.typography.bodySmall)
                if (host.hostPin.isNotBlank()) {
                    Text("SSH pin: ${host.hostPin.take(24)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = "Перезапустить сервер",
                    onClick = { vm.restartServer(host) },
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = "Удалить сервер",
                    onClick = { confirmUninstall = true },
                    toneError = true,
                    modifier = Modifier.weight(1f),
                )
            }
            AppSecondaryButton(
                text = if (showLogs) "Скрыть логи сервера" else "Логи сервера",
                onClick = {
                    if (showLogs) { showLogs = false } else { showLogs = true; vm.loadServerLogs(host) }
                },
                icon = Icons.Filled.Refresh,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showLogs) {
                if (serverLogs.isEmpty()) {
                    Text("Лог пока пуст", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    serverLogs.takeLast(80).forEach { e ->
                        Text(
                            text = "${e.time.takeLast(8)} ${e.level.uppercase()}: ${e.message}",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (e.level == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            AppPrimaryButton(
                text = "Управление доступами и ссылками",
                onClick = onOpenAccess,
                icon = Icons.Filled.People,
                modifier = Modifier.fillMaxWidth(),
            )
            AppSecondaryButton(
                text = "Создать клиентский профиль",
                onClick = { vm.createProfileFromHost(host) },
                icon = Icons.Filled.Key,
                modifier = Modifier.fillMaxWidth(),
            )
            AppSecondaryButton(
                text = "Обновить / переустановить по SSH",
                onClick = onDeploy,
                icon = Icons.Filled.CloudUpload,
                modifier = Modifier.fillMaxWidth(),
            )
            AppSecondaryButton(
                text = "Удалить сервер из списка",
                onClick = { confirmDelete = true },
                icon = Icons.Filled.Delete,
                toneError = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text("Удалить сервер на VPS?") },
            text = { Text("Будет остановлен сервис framecraft и удалён бинарник. Конфигурация в /etc/framecraft сохранится. Действие выполнится по SSH.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    vm.uninstallServer(host, host.sshPassword) { }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmUninstall = false }) { Text("Отмена") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить сервер?") },
            text = { Text("Запись «${host.name.ifBlank { host.host }}» будет удалена из приложения (на самом VPS ничего не изменится).") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteHost(host.id); onBack() }) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun AccessListScreen(
    vm: AppViewModel,
    host: ManagedHost,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val list by vm.accessList.collectAsStateWithLifecycle()
    val busy by vm.adminBusy.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var qrPayload by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = "Доступы VPS", onBack = onBack) {
            IconButton(onClick = { vm.refreshServerAdmin(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
            }
            IconButton(onClick = { showCreate = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить доступ")
            }
        }

        if (busy) {
            Box(modifier = Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp))
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(list, key = { it.id }) { item ->
                AppSectionCard(
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    shape = AppShapes.lg,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.label.ifBlank { item.id },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Устройства: ${item.deviceCount}${if (item.maxDevices > 0) "/${item.maxDevices}" else ""} · ↑${formatBytes(item.upBytes)} ↓${formatBytes(item.downBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val protoText = if (item.protocols.isEmpty()) "любой" else item.protocols.joinToString("/")
                            val methodText = if (item.methods.isEmpty()) "любой" else item.methods.joinToString("/")
                            Text(
                                text = "Протокол: $protoText · Метод: $methodText",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = AppShapes.sm,
                            color = if (item.disabled) MaterialTheme.colorScheme.errorContainer else FrameCraftColors.connected.copy(alpha = 0.16f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ) {
                            Text(
                                text = if (item.disabled) "выкл" else "активен",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.disabled) MaterialTheme.colorScheme.onErrorContainer else FrameCraftColors.connected,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppSecondaryButton(
                            text = if (item.disabled) "Вкл" else "Выкл",
                            onClick = { vm.toggleServerAccess(host, item) },
                            height = 38.dp,
                            modifier = Modifier.weight(1f),
                        )
                        AppSecondaryButton(
                            text = "+30 дн.",
                            onClick = { vm.extendServerAccess(host, item.id, 30) },
                            height = 38.dp,
                            modifier = Modifier.weight(1f),
                        )
                        AppSecondaryButton(
                            text = "Сброс",
                            onClick = { vm.resetServerDevices(host, item.id) },
                            height = 38.dp,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            vm.generateServerLink(
                                host = host,
                                entry = item,
                                protocol = item.protocols.firstOrNull() ?: "fctt",
                                method = item.methods.firstOrNull() ?: "raw",
                            ) { uri -> qrPayload = uri }
                        }) {
                            Icon(Icons.Filled.QrCode2, contentDescription = "Ссылка fctt://")
                        }
                        IconButton(onClick = { vm.deleteServerAccess(host, item.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        var label by remember { mutableStateOf("") }
        var password by remember { mutableStateOf(FrameCraftStore.generatePassword()) }
        var maxDev by remember { mutableStateOf("0") }
        var protocol by remember { mutableStateOf("") }
        var method by remember { mutableStateOf("") }
        val protocolOptions = listOf("", "fctt", "qwdtt", "csqtt", "mrtt", "olcrtc", "openflux", "openfluxkey", "wdttplus", "freeturn")
        val methodOptions = listOf("", "raw", "dtls", "wg", "socks", "ws", "turn", "s3", "webrtc", "probe")
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Новый доступ") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(label, { label = it }, label = { Text("Имя / метка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text("Пароль доступа") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        maxDev,
                        { maxDev = it.filter(Char::isDigit) },
                        label = { Text("Лимит устройств (0 = без лимита)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Протокол ключа", style = MaterialTheme.typography.labelMedium)
                    protocolOptions.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { o ->
                                OutlinedButton(
                                    onClick = { protocol = o },
                                    shape = AppShapes.md,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (protocol == o) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (o.isEmpty()) "любой" else o, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    Text("Метод", style = MaterialTheme.typography.labelMedium)
                    methodOptions.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { o ->
                                OutlinedButton(
                                    onClick = { method = o },
                                    shape = AppShapes.md,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (method == o) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (o.isEmpty()) "любой" else o, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (password.isNotBlank()) {
                        vm.createServerAccess(
                            host = host,
                            label = label.ifBlank { "User" },
                            password = password,
                            maxDevices = maxDev.toIntOrNull() ?: 0,
                            protocols = if (protocol.isBlank()) emptyList() else listOf(protocol),
                            methods = if (method.isBlank()) emptyList() else listOf(method),
                        )
                        showCreate = false
                    }
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Отмена") } },
        )
    }

    qrPayload?.let { uri ->
        QrCodeDialog(
            title = "Ссылка доступа fctt://",
            payload = uri,
            onCopy = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FrameCraft Link", uri))
                Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { qrPayload = null },
        )
    }
}

@Composable
private fun ServerDeployScreen(
    vm: AppViewModel,
    initial: ManagedHost,
    onBack: () -> Unit,
) {
    val deployLog by vm.deployLog.collectAsStateWithLifecycle()
    var h by remember { mutableStateOf(initial) }
    var sshPass by remember { mutableStateOf(initial.sshPassword) }
    var connPass by remember { mutableStateOf(initial.password.ifBlank { FrameCraftStore.generatePassword() }) }
    var dtlsPort by remember { mutableStateOf(initial.dtlsPort.toString()) }
    var rawPort by remember { mutableStateOf(initial.rawPort.toString()) }
    var dns by remember { mutableStateOf("1.1.1.1,1.0.0.1") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(
            title = if (initial.host.isBlank()) "Новый VPS" else "Деплой ${initial.host}",
            onBack = onBack,
        )

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(h.name, { h = h.copy(name = it) }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(h.host, { h = h.copy(host = it.trim()) }, label = { Text("IP / домен VPS") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(h.sshUser, { h = h.copy(sshUser = it.trim()) }, label = { Text("SSH пользователь") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(
                    h.sshPort.toString(),
                    { h = h.copy(sshPort = it.toIntOrNull() ?: 22) },
                    label = { Text("SSH порт") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.width(105.dp),
                )
            }
            OutlinedTextField(
                sshPass,
                { sshPass = it; h = h.copy(sshPassword = it) },
                label = { Text("SSH пароль") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                h.sshKey,
                { h = h.copy(sshKey = it) },
                label = { Text("SSH приватный ключ (если без пароля)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                connPass,
                { connPass = it; h = h.copy(password = it) },
                label = { Text("Пароль соединения") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    dtlsPort,
                    { dtlsPort = it.filter(Char::isDigit) },
                    label = { Text("Порт listen") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    rawPort,
                    { rawPort = it.filter(Char::isDigit) },
                    label = { Text("Порт raw") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(dns, { dns = it }, label = { Text("DNS сервера") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            AppPrimaryButton(
                text = if (busy) "Установка…" else "Установить framecraft-server по SSH",
                onClick = {
                    busy = true
                    val updated = h.copy(
                        sshPassword = sshPass,
                        password = connPass,
                        dtlsPort = dtlsPort.toIntOrNull() ?: 56000,
                        rawPort = rawPort.toIntOrNull() ?: 56003,
                    )
                    vm.saveHost(updated)
                    vm.deploy(
                        h = updated,
                        sshPassword = sshPass,
                        rawPort = updated.rawPort,
                        dtlsPort = updated.dtlsPort,
                        dns = dns,
                    ) {
                        busy = false
                    }
                },
                enabled = !busy && h.host.isNotBlank() && connPass.isNotBlank(),
                icon = if (busy) null else Icons.Filled.CloudUpload,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (deployLog.isNotBlank()) {
            AppSectionCard {
                Text("Вывод установщика", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    text = deployLog.takeLast(3000),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
