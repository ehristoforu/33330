package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.AccessEntry
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.theme.AppShapes

@Composable
internal fun AccessDetailsDialog(
    ctx: Context,
    item: AccessEntry,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReset: () -> Unit,
    onRemoveDevice: (String) -> Unit,
    onEdit: () -> Unit,
    onLink: (String, String) -> Unit,
) {
    var protocol by remember(item.id) { mutableStateOf(item.protocols.firstOrNull() ?: "qwdtt") }
    var method by remember(item.id) { mutableStateOf(item.methods.firstOrNull() ?: "raw") }
    var protoMenu by remember { mutableStateOf(false) }
    var methodMenu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.label.ifBlank { item.id }) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Пароль", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        Text(item.password, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать пароль")
                    }
                }
                Text("ID: ${item.id}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(expiryLabel(item.expiresAt), style = MaterialTheme.typography.bodySmall)
                Text(
                    "Трафик: ↑${formatBytes(item.upBytes)} ↓${formatBytes(item.downBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Протоколы: ${if (item.protocols.isEmpty()) "любые" else item.protocols.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                Text("Методы: ${if (item.methods.isEmpty()) "любые" else item.methods.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)

                Text("Устройства (${item.deviceCount})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                if (item.devices.isEmpty()) {
                    Text("Пока не подключались", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                } else {
                    item.devices.forEach { device ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = (if (device.ip.isNotBlank()) device.ip else device.id.take(10)) +
                                    if (device.lastSeen > 0) " · ${formatTime(device.lastSeen)}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onRemoveDevice(device.id) }) {
                                Text("Отвязать", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    TextButton(onClick = onReset) { Text("Сбросить все устройства") }
                }

                Text("Ссылка подключения", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { protoMenu = true }, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
                            Text(protocol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(protoMenu, { protoMenu = false }) {
                            SERVER_PROTOCOL_OPTIONS.forEach { p ->
                                DropdownMenuItem(text = { Text(p) }, onClick = { protocol = p; protoMenu = false })
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { methodMenu = true }, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
                            Text(method, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(methodMenu, { methodMenu = false }) {
                            SERVER_METHOD_OPTIONS.forEach { m ->
                                DropdownMenuItem(text = { Text(m) }, onClick = { method = m; methodMenu = false })
                            }
                        }
                    }
                }
                AppPrimaryButton(
                    text = "Показать QR и ссылку",
                    onClick = { onLink(protocol, method) },
                    icon = Icons.Filled.QrCode2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onEdit) { Text("Редактировать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
internal fun AccessFormDialog(
    initial: AccessEntry?,
    host: ManagedHost,
    onDismiss: () -> Unit,
    onSubmit: (String, String, Int, Int, List<String>, List<String>) -> Unit,
) {
    var label by remember(initial?.id) { mutableStateOf(initial?.label.orEmpty()) }
    var password by remember(initial?.id) { mutableStateOf(initial?.password ?: FrameCraftStore.generatePassword()) }
    var maxDev by remember(initial?.id) { mutableStateOf((initial?.maxDevices ?: 0).toString()) }
    var days by remember(initial?.id) { mutableStateOf(if (initial == null) "30" else "0") }
    var protocol by remember(initial?.id) { mutableStateOf(initial?.protocols?.firstOrNull().orEmpty()) }
    var method by remember(initial?.id) { mutableStateOf(initial?.methods?.firstOrNull().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый ключ" else "Редактировать ключ") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(label, { label = it }, label = { Text("Имя / метка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Пароль подключения") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    maxDev,
                    { maxDev = it.filter(Char::isDigit) },
                    label = { Text("Лимит устройств (0 = без лимита)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    days,
                    { days = it.filter(Char::isDigit) },
                    label = { Text(if (initial == null) "Срок действия, дней (0 = бессрочно)" else "Продлить, дней (0 = не менять)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Протокол", style = MaterialTheme.typography.labelMedium)
                val protoOptions = listOf("") + SERVER_PROTOCOL_OPTIONS
                protoOptions.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { o ->
                            ProtocolChip(
                                label = o.ifEmpty { "любой" },
                                selected = protocol == o,
                                modifier = Modifier.weight(1f),
                            ) { protocol = o }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Text("Метод", style = MaterialTheme.typography.labelMedium)
                val methodOptions = listOf("") + SERVER_METHOD_OPTIONS
                methodOptions.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { o ->
                            ProtocolChip(
                                label = o.ifEmpty { "любой" },
                                selected = method == o,
                                modifier = Modifier.weight(1f),
                            ) { method = o }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (password.isNotBlank()) {
                    onSubmit(
                        label.trim().ifBlank { "User" },
                        password.trim(),
                        maxDev.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        days.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        if (protocol.isBlank()) emptyList() else listOf(protocol),
                        if (method.isBlank()) emptyList() else listOf(method),
                    )
                }
            }) { Text(if (initial == null) "Создать" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

internal fun copyText(ctx: Context, text: String, toast: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("FrameCraft", text))
    Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show()
}
