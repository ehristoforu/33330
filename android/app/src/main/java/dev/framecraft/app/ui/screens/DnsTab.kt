package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsKeyPreset
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.UUID

@Composable
fun DnsTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val ctx = LocalContext.current
    val core by vm.core.collectAsStateWithLifecycle()
    var data by remember { mutableStateOf(DnsCatalog.load(ctx)) }
    var selectedKeyId by remember { mutableStateOf(DnsCatalog.selectedKeyId(ctx)) }
    var selectedResolverId by remember { mutableStateOf(DnsCatalog.selectedResolverId(ctx)) }
    var protocol by remember {
        mutableStateOf(
            data.keys.firstOrNull { it.id == selectedKeyId }?.protocol
                ?: data.keys.firstOrNull()?.protocol
                ?: DnsCatalog.protocols.first(),
        )
    }
    var editKey by remember { mutableStateOf<DnsKeyPreset?>(null) }
    var newKey by remember { mutableStateOf(false) }
    var editResolver by remember { mutableStateOf<DnsResolverPreset?>(null) }
    var newResolver by remember { mutableStateOf(false) }

    fun persist(next: DnsCatalogData) {
        data = next
        DnsCatalog.save(ctx, next)
    }

    val keys = data.keys.filter { it.protocol.equals(protocol, true) }
    val selectedKey = data.keys.firstOrNull { it.id == selectedKeyId } ?: keys.firstOrNull() ?: data.keys.firstOrNull()
    val selectedResolver = data.resolvers.firstOrNull { it.id == selectedResolverId } ?: data.resolvers.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("DNS-туннели", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "StormDNS, CottenDNS, SlipNet, DNSTT и другие через native-клиенты",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (core.running) {
                OutlinedButton(onClick = { onDisconnect() }) { Text(if (core.connected) "Стоп" else "Отмена") }
            } else {
                Button(onClick = {
                    val key = selectedKey
                    val resolver = selectedResolver
                    if (key == null) {
                        vm.notify("Выберите DNS-ключ")
                        return@Button
                    }
                    val servers = resolver?.servers.orEmpty()
                    if (servers.isEmpty()) {
                        vm.notify("Выберите список DNS-резолверов")
                        return@Button
                    }
                    runCatching {
                        val parsed = LinkParser.parse(key.key)
                        parsed.copy(id = "dns-active", name = key.name.ifBlank { parsed.name }, dns = servers)
                    }.onSuccess { p ->
                        DnsCatalog.select(ctx, key.id, resolver?.id.orEmpty())
                        CoreController.log("[dns] ключ «${key.name}», резолверов: ${servers.size}")
                        vm.saveProfile(p)
                        vm.setActive(p.id)
                        vm.setNetMode("dns")
                        onConnect()
                    }.onFailure { vm.notify("DNS-ключ: ${it.message}") }
                }) { Text("Подключить") }
            }
        }

        AppSectionCard(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Протокол", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            DnsCatalog.protocols.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { p ->
                        ProtocolChip(p, protocol.equals(p, true), modifier = Modifier.weight(1f)) {
                            protocol = p
                            keys.firstOrNull { it.protocol.equals(p, true) }?.let { selectedKeyId = it.id }
                        }
                    }
                }
            }
        }

        AppSectionCard(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ключи · $protocol", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { newKey = true }) { Icon(Icons.Filled.Add, contentDescription = "Добавить ключ") }
            }
            if (keys.isEmpty()) {
                Text("Нет ключей для $protocol. Добавьте ссылку ключа.", style = MaterialTheme.typography.bodySmall)
            }
            keys.forEach { item ->
                val on = selectedKey?.id == item.id
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ProtocolChip(item.name, on, modifier = Modifier.weight(1f)) { selectedKeyId = item.id }
                    IconButton(onClick = { editKey = item }) { Icon(Icons.Filled.Edit, contentDescription = "Изменить") }
                    IconButton(onClick = {
                        val next = data.copy(keys = data.keys.filterNot { it.id == item.id })
                        if (selectedKeyId == item.id) selectedKeyId = next.keys.firstOrNull { it.protocol.equals(protocol, true) }?.id.orEmpty()
                        persist(next)
                    }) { Icon(Icons.Filled.Delete, contentDescription = "Удалить") }
                }
            }
        }

        AppSectionCard(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DNS-резолверы", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { newResolver = true }) { Icon(Icons.Filled.Add, contentDescription = "Добавить резолверы") }
            }
            data.resolvers.forEach { item ->
                val on = selectedResolver?.id == item.id
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        ProtocolChip(item.name, on, modifier = Modifier.fillMaxWidth()) { selectedResolverId = item.id }
                        Text(
                            "${item.servers.size} серверов · ${item.servers.take(2).joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { editResolver = item }) { Icon(Icons.Filled.Edit, contentDescription = "Изменить") }
                    IconButton(onClick = {
                        val next = data.copy(resolvers = data.resolvers.filterNot { it.id == item.id })
                        if (selectedResolverId == item.id) selectedResolverId = next.resolvers.firstOrNull()?.id.orEmpty()
                        persist(next)
                    }) { Icon(Icons.Filled.Delete, contentDescription = "Удалить") }
                }
            }
        }
    }

    val keyDialog = editKey
    val resolverDialog = editResolver
    if (newKey || keyDialog != null) {
        DnsKeyDialog(
            initial = keyDialog,
            defaultProtocol = protocol,
            onDismiss = { newKey = false; editKey = null },
            onSave = { item ->
                val nextKeys = if (keyDialog == null) data.keys + item else data.keys.map { if (it.id == item.id) item else it }
                persist(data.copy(keys = nextKeys))
                selectedKeyId = item.id
                protocol = item.protocol
                newKey = false; editKey = null
            },
        )
    }
    if (newResolver || resolverDialog != null) {
        DnsResolverDialog(
            initial = resolverDialog,
            onDismiss = { newResolver = false; editResolver = null },
            onSave = { item ->
                val next = if (resolverDialog == null) data.resolvers + item else data.resolvers.map { if (it.id == item.id) item else it }
                persist(data.copy(resolvers = next))
                selectedResolverId = item.id
                newResolver = false; editResolver = null
            },
        )
    }
}

@Composable
private fun DnsKeyDialog(
    initial: DnsKeyPreset?,
    defaultProtocol: String,
    onDismiss: () -> Unit,
    onSave: (DnsKeyPreset) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: defaultProtocol) }
    var key by remember { mutableStateOf(initial?.key.orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый DNS-ключ" else "Изменить ключ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DnsCatalog.protocols.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { p ->
                            ProtocolChip(p, protocol == p, modifier = Modifier.weight(1f)) { protocol = p }
                        }
                    }
                }
                OutlinedTextField(
                    key,
                    { key = it },
                    label = { Text("Ссылка ключа") },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = key.trim()
                val result = runCatching { LinkParser.parse(clean) }
                if (result.isFailure) {
                    error = "Ключ не распознан: ${result.exceptionOrNull()?.message}"
                    return@TextButton
                }
                onSave(DnsKeyPreset(initial?.id ?: UUID.randomUUID().toString(), name.trim().ifBlank { protocol }, protocol, clean))
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun DnsResolverDialog(
    initial: DnsResolverPreset?,
    onDismiss: () -> Unit,
    onSave: (DnsResolverPreset) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var servers by remember { mutableStateOf(initial?.servers?.joinToString("\n").orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый список DNS" else "Изменить DNS-резолверы") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Название пресета") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    servers,
                    { servers = it },
                    label = { Text("IP или IP:порт, по одному в строке") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val list = DnsCatalog.parseServers(servers)
                if (name.isBlank() || list.isEmpty()) {
                    error = "Укажите название и хотя бы один сервер"
                    return@TextButton
                }
                onSave(DnsResolverPreset(initial?.id ?: UUID.randomUUID().toString(), name.trim(), list))
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
