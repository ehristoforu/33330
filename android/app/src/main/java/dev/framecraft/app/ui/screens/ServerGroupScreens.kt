package dev.framecraft.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployBundle
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.AppShapes

@Composable
private fun GroupField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    number: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = minLines,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun ProtocolBadge(badge: String, selected: Boolean) {
    Surface(
        shape = AppShapes.md,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            badge,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    Surface(
        shape = AppShapes.md,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun ServerCreateScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var sshPort by remember { mutableStateOf("22") }
    var sshUser by remember { mutableStateOf("root") }
    var sshPassword by remember { mutableStateOf("") }
    var sshKey by remember { mutableStateOf("") }
    var keyPassword by remember { mutableStateOf("") }
    var sudoPassword by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val kinds = DeployKinds.all

    fun toggle(kind: String) {
        selected = if (kind in selected) selected - kind else selected + kind
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = "Новый сервер", onBack = onBack)
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("VPS и SSH", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                "Данные подключения общие для всех протоколов на этом сервере",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GroupField(name, { name = it }, "Название сервера")
            GroupField(host, { host = it.trim() }, "IP / домен VPS")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GroupField(sshUser, { sshUser = it.trim() }, "SSH пользователь", Modifier.weight(1f))
                GroupField(sshPort, { v -> v.filter(Char::isDigit).let { sshPort = it } }, "SSH порт", Modifier.width(100.dp), number = true)
            }
            GroupField(sshPassword, { sshPassword = it }, "SSH пароль", password = true)
            GroupField(keyPassword, { keyPassword = it }, "Пароль SSH-ключа", password = true)
            GroupField(sshKey, { sshKey = it }, "SSH приватный ключ (если без пароля)", singleLine = false, minLines = 2)
            GroupField(sudoPassword, { sudoPassword = it }, "Пароль sudo (если не root)", password = true)
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Протоколы", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                StatusPill("выбрано ${selected.size}", selected.isNotEmpty())
            }
            Text(
                "Каждый протокол ставится отдельной службой. Порты и секреты подбираются автоматически без пересечений — их можно изменить позже.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (info in kinds) {
                val checked = info.id in selected
                val error = if (checked) null else DeployBundle.kindsConflict(info.id, selected)
                val enabled = checked || error == null
                val border = if (checked) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Surface(
                    shape = AppShapes.lg,
                    color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = border,
                    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { if (enabled) toggle(info.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { if (enabled) toggle(info.id) }, enabled = enabled)
                        ProtocolBadge(info.badge, checked)
                        Column(Modifier.weight(1f)) {
                            Text(
                                info.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                error ?: info.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        AppPrimaryButton(
            text = if (selected.isEmpty()) "Выберите протоколы" else "Создать сервер · ${selected.size}",
            onClick = {
                val port = sshPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
                val ordered = kinds.map { it.id }.filter { it in selected }
                val id = vm.createServerGroup(
                    name = name,
                    host = host,
                    sshPort = port,
                    sshUser = sshUser,
                    sshPassword = sshPassword,
                    sshKey = sshKey,
                    keyPassword = keyPassword,
                    sudoPassword = sudoPassword,
                    kinds = ordered,
                )
                onCreated(id)
            },
            enabled = host.isNotBlank() && (sshPassword.isNotBlank() || sshKey.isNotBlank()) && selected.isNotEmpty(),
            icon = Icons.Filled.CloudUpload,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ProtocolPickerDialog(
    existing: List<ManagedHost>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val items = DeployBundle.available(existing)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить протокол", fontWeight = FontWeight.Medium) },
        text = {
            if (items.isEmpty()) {
                Text("Все совместимые протоколы уже добавлены", style = MaterialTheme.typography.bodySmall)
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (info in items) {
                        Surface(
                            shape = AppShapes.lg,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth().clickable { onPick(info.id) },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ProtocolBadge(info.badge, false)
                                Column(Modifier.weight(1f)) {
                                    Text(info.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                    Text(info.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
internal fun ServerGroupOverviewScreen(
    vm: AppViewModel,
    groupId: String,
    members: List<ManagedHost>,
    onBack: () -> Unit,
    onOpenHost: (String) -> Unit,
    onDeploy: (String) -> Unit,
    onClients: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val lead = members.firstOrNull()
    val deployState by vm.deployState.collectAsStateWithLifecycle()
    var pick by remember { mutableStateOf(false) }

    if (lead == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val runningHere = deployState.running && members.any { it.id == deployState.serverId }
    val installedCount = members.count { DeployKinds.isInstalled(it) }
    val manageable = members.firstOrNull {
        DeployKinds.isInstalled(it) && (DeployAdmin.available(it) || it.kind == DeployKinds.CSQTT)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = lead.groupName.ifBlank { lead.host.ifBlank { "Сервер" } }, onBack = onBack) {
            IconButton(onClick = { pick = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить протокол", tint = MaterialTheme.colorScheme.primary)
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("VPS ${lead.host}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${lead.sshUser}@${lead.host}:${lead.sshPort}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill("$installedCount / ${members.size} устан.", installedCount > 0)
            }
            if (lead.hostPin.isNotBlank()) {
                Text("SSH pin: ${lead.hostPin.take(28)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (runningHere) {
                Text("Выполняется: ${deployState.step} (${deployState.percent}%)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                LinearProgressIndicator(progress = { deployState.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Text(
                "Протоколы запускаются отдельными службами на этом VPS. Выберите протокол, чтобы установить его или создать ключи.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (manageable != null) {
                AppSecondaryButton(
                    text = "Ключи и ссылки протоколов",
                    onClick = { onClients(manageable.id) },
                    icon = Icons.Filled.People,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        for (h in members) {
            val info = DeployKinds.info(h.kind)
            val installed = DeployKinds.isInstalled(h)
            val ports = DeployBundle.portsOf(h).joinToString(" · ") { "${it.first} ${it.second}" }
            val link = h.profileLink.ifBlank { deployState.config.takeIf { deployState.serverId == h.id } ?: "" }
            val keysReady = installed && (DeployAdmin.available(h) || h.kind == DeployKinds.CSQTT)
            val border = if (installed) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            AppSectionCard(border = border, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    ProtocolBadge(info.badge, installed)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(info.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(info.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    StatusPill(if (installed) "вкл" else "выкл", installed)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (installed) "Установлен${if (h.version.isNotBlank()) " · v${h.version}" else ""}" else "Не установлен",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ports.isNotBlank()) {
                    Text("Порты: $ports", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (link.isNotBlank()) {
                    Surface(
                        shape = AppShapes.lg,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                link,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { copyText(ctx, link, "Ссылка скопирована") }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать ссылку", modifier = Modifier.padding(2.dp))
                            }
                        }
                    }
                    if (!link.startsWith("http")) {
                        AppSecondaryButton(
                            text = "Добавить профиль в приложение",
                            onClick = { if (vm.addFromLink(link)) vm.notify("Профиль добавлен") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                AppPrimaryButton(
                    text = if (installed) "Настроить / обновить по SSH" else "Установить по SSH",
                    onClick = { onDeploy(h.id) },
                    icon = Icons.Filled.CloudUpload,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (keysReady) {
                        AppSecondaryButton(
                            text = if (h.kind == DeployKinds.CSQTT) "Панель и ключи" else "Ключи и клиенты",
                            onClick = { onClients(h.id) },
                            icon = Icons.Filled.People,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    AppSecondaryButton(
                        text = "Открыть / удалить",
                        onClick = { onOpenHost(h.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Новый протокол", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                "Добавьте ещё один совместимый протокол на этот же VPS. Свободные порты подберутся автоматически.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppSecondaryButton(
                text = "Добавить протокол",
                onClick = { pick = true },
                icon = Icons.Filled.Add,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (pick) {
        ProtocolPickerDialog(
            existing = members,
            onDismiss = { pick = false },
            onPick = { kind ->
                pick = false
                val id = vm.addServerProtocol(groupId, kind)
                if (id != null) onDeploy(id)
            },
        )
    }
}
