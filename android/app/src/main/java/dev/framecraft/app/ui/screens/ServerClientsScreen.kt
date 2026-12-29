package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.deploy.ManagedClient
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog

@Composable
internal fun ServerClientsScreen(
    vm: AppViewModel,
    initialHost: ManagedHost,
    siblings: List<ManagedHost> = emptyList(),
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val switchable = (listOf(initialHost) + siblings).distinctBy { it.id }
        .filter { it.id == initialHost.id || DeployAdmin.available(it) || it.kind == DeployKinds.CSQTT }
    var selectedId by remember(initialHost.id) { mutableStateOf(initialHost.id) }
    val host = switchable.firstOrNull { it.id == selectedId } ?: initialHost
    val clients by vm.adminClients.collectAsStateWithLifecycle()
    val busy by vm.adminBusy.collectAsStateWithLifecycle()
    val error by vm.adminError.collectAsStateWithLifecycle()
    var addOpen by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<ManagedClient?>(null) }
    var editing by remember { mutableStateOf<ManagedClient?>(null) }
    var removing by remember { mutableStateOf<ManagedClient?>(null) }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    var confirmUnbind by remember { mutableStateOf<ManagedClient?>(null) }
    val panel = DeployAdmin.panelInfo(host)
    val canAdd = host.kind in setOf(
        DeployKinds.QWDTT, DeployKinds.MRTT, DeployKinds.WDTT_PLUS, DeployKinds.FREETURN,
        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY,
    )
    val available = DeployAdmin.available(host)

    LaunchedEffect(host.id, host.installed) {
        if (available) vm.refreshServerClients(host)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppBackHeader(title = "Клиенты · ${DeployKinds.title(host.kind)}", onBack = onBack) {
            if (available) IconButton(onClick = { vm.refreshServerClients(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
            }
            if (canAdd) IconButton(onClick = { addOpen = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить", tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (switchable.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (m in switchable) {
                    ProtocolChip(
                        label = DeployKinds.title(m.kind),
                        selected = m.id == host.id,
                        onClick = {
                            selectedId = m.id
                            addOpen = false
                            details = null
                            editing = null
                            removing = null
                            confirmUnbind = null
                        },
                    )
                }
            }
        }
        if (busy) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp)) }
        if (!error.isNullOrBlank()) {
            AppSectionCard(contentPadding = PaddingValues(12.dp)) {
                Text("Ошибка: $error", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (panel != null) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(panel.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(panel.url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (panel.login.isNotBlank()) Text("Логин: ${panel.login}", style = MaterialTheme.typography.bodySmall)
                if (panel.password.isNotBlank()) Text("Пароль / токен: ${panel.password.take(28)}${if (panel.password.length > 28) "…" else ""}", style = MaterialTheme.typography.bodySmall)
                if (panel.notes.isNotBlank()) Text(panel.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton("Копировать URL", { copyText(ctx, panel.url, "URL скопирован") }, Modifier.weight(1f))
                    if (panel.password.isNotBlank()) AppSecondaryButton("Копировать пароль", { copyText(ctx, panel.password, "Скопировано") }, Modifier.weight(1f))
                }
            }
        }
        if (host.kind == DeployKinds.CSQTT) {
            AppSectionCard {
                Text("CSQTT управляется через веб-панель", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (!available) {
            AppSectionCard {
                Text("Сначала установите сервер, чтобы управлять клиентами", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (clients.isEmpty() && !busy) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Клиентов пока нет", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (canAdd) AppPrimaryButton("Добавить клиента", { addOpen = true }, icon = Icons.Filled.Add, modifier = Modifier.fillMaxWidth())
            }
        } else if (clients.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(clients, key = { it.id + "|" + it.password }) { c ->
                    val colors = MaterialTheme.colorScheme
                    AppSectionCard(
                        modifier = Modifier.fillMaxWidth().clickable { details = c },
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (c.detail.isNotBlank()) Text(c.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (c.disabled) Text("выкл", style = MaterialTheme.typography.labelSmall, color = colors.error)
                        }
                        val meta = buildList {
                            if (c.expiresAt > 0) add(expiryLabel(c.expiresAt))
                            if (c.upBytes > 0 || c.downBytes > 0) add("↑${formatBytes(c.upBytes)} ↓${formatBytes(c.downBytes)}")
                            if (c.devices > 0) add("устройств: ${c.devices}")
                            if (c.maxDevices > 0) add("лимит: ${c.maxDevices}")
                        }.joinToString(" · ")
                        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (addOpen) {
        ClientFormDialog(host = host, initial = null, onDismiss = { addOpen = false }) { label, hashes, days, maxDevices, password, docUrl ->
            addOpen = false
            vm.createServerClient(host, label, hashes, days, maxDevices, password, docUrl)
        }
    }
    editing?.let { c ->
        ClientFormDialog(host = host, initial = c, onDismiss = { editing = null }) { label, hashes, days, maxDevices, password, _ ->
            editing = null
            vm.updateServerClient(host, c, label, hashes, days, maxDevices, password)
        }
    }
    details?.let { c ->
        ClientDetailsDialog(
            host = host,
            client = c,
            onDismiss = { details = null },
            onLink = {
                details = null
                vm.serverClientLink(host, c) { link -> qrPayload = link }
            },
            onEdit = { details = null; editing = c },
            onToggle = {
                details = null
                vm.updateServerClient(host, c, c.label, c.hashes, 0, c.maxDevices, "", disabled = !c.disabled)
            },
            onDelete = { details = null; removing = c },
            onUnbind = { confirmUnbind = c },
            onCopy = { text -> copyText(ctx, text, "Скопировано") },
        )
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Удалить клиента?") },
            text = { Text("«${c.title}» перестанет подключаться к серверу.") },
            confirmButton = { TextButton(onClick = { removing = null; vm.deleteServerClient(host, c) }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Отмена") } },
        )
    }
    confirmUnbind?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmUnbind = null },
            title = { Text("Отвязать устройства?") },
            text = { Text("Устройство клиента «${c.title}» будет отвязано от сервера.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = null
                    val device = c.detail.split(",").firstOrNull()?.trim().orEmpty()
                    vm.unbindServerClient(host, c, device)
                }) { Text("Отвязать", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmUnbind = null }) { Text("Отмена") } },
        )
    }
    qrPayload?.let { payload ->
        QrCodeDialog(
            title = "Ссылка клиента",
            payload = payload,
            onCopy = { copyText(ctx, payload, "Ссылка скопирована") },
            onDismiss = { qrPayload = null },
        )
    }
}

@Composable
private fun ClientFormDialog(
    host: ManagedHost,
    initial: ManagedClient?,
    onDismiss: () -> Unit,
    onSubmit: (String, String, Int, Int, String, String) -> Unit,
) {
    val kind = host.kind
    var label by remember(initial?.id) { mutableStateOf(initial?.label.orEmpty()) }
    var hashes by remember(initial?.id) { mutableStateOf(initial?.hashes.orEmpty()) }
    var days by remember(initial?.id) { mutableStateOf(if (initial == null && kind == DeployKinds.WDTT_PLUS) "30" else if (initial == null) "30" else "0") }
    var maxDevices by remember(initial?.id) { mutableStateOf((initial?.maxDevices ?: if (kind == DeployKinds.QWDTT || kind == DeployKinds.MRTT) 1 else 0).toString()) }
    var password by remember(initial?.id) { mutableStateOf("") }
    var docUrl by remember(initial?.id) { mutableStateOf(initial?.detail.orEmpty()) }
    val isOpenFlux = kind == DeployKinds.OPENFLUX || kind == DeployKinds.OPENFLUX_KEY
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый клиент" else "Изменить клиента") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text(if (kind == DeployKinds.FREETURN) "Имя клиента" else "Имя / метка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (isOpenFlux) {
                    OutlinedTextField(docUrl, { docUrl = it.trim() }, label = { Text("Ссылка на документ (doc_url)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = initial == null)
                }
                if (kind == DeployKinds.QWDTT || kind == DeployKinds.WDTT_PLUS) {
                    OutlinedTextField(hashes, { hashes = it }, label = { Text("VK hashes (через запятую)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (!isOpenFlux && kind != DeployKinds.FREETURN) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text(if (initial == null) "Дней" else "Продлить, дней") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        if (kind != DeployKinds.WDTT_PLUS) {
                            OutlinedTextField(maxDevices, { maxDevices = it.filter(Char::isDigit) }, label = { Text("Устройств") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (kind == DeployKinds.WDTT_PLUS) {
                    OutlinedTextField(password, { password = it }, label = { Text(if (initial == null) "Пароль (необязательно)" else "Новый пароль (необязательно)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSubmit(
                    label.trim().ifBlank { if (kind == DeployKinds.FREETURN) "client" else "Клиент" },
                    hashes.trim(),
                    days.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    maxDevices.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    password.trim(),
                    docUrl.trim(),
                )
            }) { Text(if (initial == null) "Создать" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ClientDetailsDialog(
    host: ManagedHost,
    client: ManagedClient,
    onDismiss: () -> Unit,
    onLink: () -> Unit,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onUnbind: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(client.title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (client.password.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(client.password, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onCopy(client.password) }) { Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать", modifier = Modifier.size(18.dp)) }
                }
                if (client.hashes.isNotBlank()) {
                    Text("Hashes: ${client.hashes}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (client.detail.isNotBlank()) {
                    Text(client.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (client.expiresAt > 0) Text(expiryLabel(client.expiresAt), style = MaterialTheme.typography.bodySmall)
                Text("Трафик: ↑${formatBytes(client.upBytes)} ↓${formatBytes(client.downBytes)}", style = MaterialTheme.typography.bodySmall)
                if (client.disabled) Text("Отключён", style = MaterialTheme.typography.bodySmall, color = colors.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton("Ссылка и QR", onLink, icon = Icons.Filled.QrCode2, modifier = Modifier.weight(1f))
                    AppSecondaryButton("Изменить", onEdit, icon = Icons.Filled.Edit, modifier = Modifier.weight(1f))
                }
                if (host.kind in setOf(DeployKinds.QWDTT, DeployKinds.WDTT_PLUS, DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY)) {
                    AppSecondaryButton(if (client.disabled) "Включить" else "Отключить", onToggle, modifier = Modifier.fillMaxWidth())
                }
                if (host.kind in setOf(DeployKinds.QWDTT, DeployKinds.MRTT, DeployKinds.WDTT_PLUS) && client.detail.isNotBlank()) {
                    AppSecondaryButton("Отвязать устройства", onUnbind, modifier = Modifier.fillMaxWidth())
                }
                AppSecondaryButton("Удалить клиента", onDelete, icon = Icons.Filled.Delete, toneError = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}
