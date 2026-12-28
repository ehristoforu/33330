package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.AccessEntry
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.FrameCraftColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val SERVER_PROTOCOL_OPTIONS = listOf(
    "qwdtt", "csqtt", "mrtt", "wdttplus", "freeturn", "olcrtc", "openflux", "openfluxkey",
    "s3bypass", "aivpn", "sstp", "jorey", "tots", "dnstt", "vaydns", "slipstream",
    "masterdns", "stormdns", "cottendns", "soar", "slipnet",
)

internal val SERVER_METHOD_OPTIONS = listOf(
    "raw", "dtls", "wg", "socks", "ws", "turn", "s3", "webrtc", "probe",
)

@Composable
internal fun AccessListScreen(
    vm: AppViewModel,
    host: ManagedHost,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val list by vm.accessList.collectAsStateWithLifecycle()
    val busy by vm.adminBusy.collectAsStateWithLifecycle()
    val error by vm.adminError.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showForm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AccessEntry?>(null) }
    var details by remember { mutableStateOf<AccessEntry?>(null) }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<AccessEntry?>(null) }

    val shown = if (query.isBlank()) list else list.filter {
        it.label.contains(query.trim(), ignoreCase = true) ||
            it.id.contains(query.trim(), ignoreCase = true) ||
            it.password.contains(query.trim(), ignoreCase = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = "Ключи сервера", onBack = onBack) {
            IconButton(onClick = { vm.refreshServerAdmin(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { editing = null; showForm = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить ключ", tint = MaterialTheme.colorScheme.primary)
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Поиск по имени, ID или паролю") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotBlank()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Очистить")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (busy) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp))
            }
        }
        if (!error.isNullOrBlank()) {
            AppSectionCard(contentPadding = PaddingValues(12.dp)) {
                Text("Ошибка: $error", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (shown.isEmpty()) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (list.isEmpty()) "Ключей пока нет" else "Ничего не найдено",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (list.isEmpty()) "Создайте ключ, чтобы выдавать доступ к серверу" else "Попробуйте изменить запрос",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppPrimaryButton(
                    text = "Новый ключ",
                    onClick = { editing = null; showForm = true },
                    icon = Icons.Filled.Add,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(shown, key = { it.id }) { item ->
                    AccessCard(
                        item = item,
                        onClick = { details = item },
                        onCopy = { copyText(ctx, item.password, "Пароль скопирован") },
                        onToggle = { vm.toggleServerAccess(host, item) },
                        onExtend = { vm.extendServerAccess(host, item.id, 30) },
                        onEdit = { editing = item; showForm = true },
                        onDelete = { confirmDelete = item },
                        onLink = { protocol, method ->
                            vm.generateServerLink(
                                host = host,
                                entry = item,
                                protocol = protocol,
                                method = method,
                            ) { uri -> qrPayload = uri }
                        },
                    )
                }
            }
        }
    }

    if (showForm) {
        AccessFormDialog(
            initial = editing,
            host = host,
            onDismiss = { showForm = false; editing = null },
            onSubmit = { label, password, maxDevices, days, protocols, methods ->
                val current = editing
                if (current == null) {
                    vm.createServerAccess(host, label, password, maxDevices, protocols, methods, days)
                } else {
                    vm.updateServerAccess(
                        host = host,
                        id = current.id,
                        label = label,
                        password = password.takeIf { it != current.password },
                        maxDevices = maxDevices,
                        addDays = days,
                        protocols = protocols,
                        methods = methods,
                    )
                }
                showForm = false
                editing = null
            },
        )
    }

    details?.let { item ->
        AccessDetailsDialog(
            ctx = ctx,
            item = item,
            onDismiss = { details = null },
            onCopy = { copyText(ctx, item.password, "Пароль скопирован") },
            onReset = { vm.resetServerDevices(host, item.id) },
            onRemoveDevice = { deviceId -> vm.removeServerDevice(host, item.id, deviceId) },
            onEdit = { details = null; editing = item; showForm = true },
            onLink = { protocol, method ->
                details = null
                vm.generateServerLink(
                    host = host,
                    entry = item,
                    protocol = protocol,
                    method = method,
                ) { uri -> qrPayload = uri }
            },
        )
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Удалить ключ?") },
            text = { Text("Ключ «${item.label.ifBlank { item.id }}» перестанет работать на сервере.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteServerAccess(host, item.id)
                    confirmDelete = null
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Отмена") } },
        )
    }

    qrPayload?.let { uri ->
        QrCodeDialog(
            title = "Ссылка подключения",
            payload = uri,
            onCopy = { copyText(ctx, uri, "Ссылка скопирована") },
            onDismiss = { qrPayload = null },
        )
    }
}

@Composable
private fun AccessCard(
    item: AccessEntry,
    onClick: () -> Unit,
    onCopy: () -> Unit,
    onToggle: () -> Unit,
    onExtend: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onLink: (String, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val proto = item.protocols.firstOrNull() ?: "qwdtt"
    val method = item.methods.firstOrNull() ?: "raw"
    AppSectionCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        shape = AppShapes.lg,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.label.ifBlank { item.id },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = expiryLabel(item.expiresAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Surface(
                shape = AppShapes.sm,
                color = if (item.disabled) colors.errorContainer else FrameCraftColors.connected.copy(alpha = 0.16f),
            ) {
                Text(
                    text = if (item.disabled) "выключен" else "активен",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.disabled) colors.onErrorContainer else FrameCraftColors.connected,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = item.password,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCopy, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать пароль", modifier = Modifier.size(18.dp))
            }
        }
        Text(
            text = "Устройства: ${item.deviceCount}${if (item.maxDevices > 0) " / ${item.maxDevices}" else ""} · " +
                "трафик ${formatBytes(item.upBytes + item.downBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Text(
            text = "Протоколы: ${if (item.protocols.isEmpty()) "любые" else item.protocols.joinToString(", ")} · " +
                "методы: ${if (item.methods.isEmpty()) "любые" else item.methods.joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppSecondaryButton(
                text = if (item.disabled) "Включить" else "Выключить",
                onClick = onToggle,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "+30 дн.",
                onClick = onExtend,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onLink(proto, method) }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.QrCode2, contentDescription = "Ссылка подключения")
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = "Редактировать")
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = colors.error)
            }
        }
    }
}

internal fun expiryLabel(expiresAt: Long): String {
    if (expiresAt <= 0) return "Срок: бессрочно"
    val expired = expiresAt * 1000L < System.currentTimeMillis()
    val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
    return (if (expired) "Истёк: " else "До: ") + fmt.format(Date(expiresAt * 1000L))
}

internal fun formatTime(seconds: Long): String =
    SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(seconds * 1000L))
