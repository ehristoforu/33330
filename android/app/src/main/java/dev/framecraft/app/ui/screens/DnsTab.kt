package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.UUID

@Composable
fun DnsTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenProfiles: () -> Unit,
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    var catalog by remember { mutableStateOf(DnsCatalog.load(ctx)) }
    var selectedProfileId by remember { mutableStateOf(DnsCatalog.selectedKeyId(ctx)) }
    var selectedResolverId by remember { mutableStateOf(DnsCatalog.selectedResolverId(ctx)) }
    var editResolver by remember { mutableStateOf<DnsResolverPreset?>(null) }
    var newResolver by remember { mutableStateOf(false) }

    val dnsProfiles = cfg.profiles.filter { NativeCarrierRegistry.isDnsProtocol(it.protocol) }
    val selectedProfile = dnsProfiles.firstOrNull { it.id == selectedProfileId }
        ?: dnsProfiles.firstOrNull { it.id == cfg.activeId }
        ?: dnsProfiles.firstOrNull()
    val selectedResolver = catalog.resolvers.firstOrNull { it.id == selectedResolverId } ?: catalog.resolvers.firstOrNull()

    fun persist(next: DnsCatalogData) {
        catalog = next
        DnsCatalog.save(ctx, next)
    }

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
                    "Профили DNS-ключей во вкладке «Профили», здесь только список резолверов",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (core.running) {
                OutlinedButton(onClick = onDisconnect) { Text(if (core.connected) "Стоп" else "Отмена") }
            } else {
                Button(onClick = {
                    val profile = selectedProfile
                    val resolver = selectedResolver
                    if (profile == null) {
                        vm.notify("Добавьте DNS-ключ во вкладке «Профили»")
                        return@Button
                    }
                    if (resolver == null || resolver.servers.isEmpty()) {
                        vm.notify("Выберите список DNS-резолверов")
                        return@Button
                    }
                    val prepared = profile.copy(dns = resolver.servers)
                    DnsCatalog.select(ctx, profile.id, resolver.id)
                    CoreController.log("[dns] профиль «${profile.name}» (${profile.protocol}), резолверов: ${resolver.servers.size}")
                    vm.saveProfile(prepared)
                    vm.setActive(prepared.id)
                    vm.setNetMode("dns")
                    onConnect()
                }) { Text("Подключить") }
            }
        }

        AppSectionCard(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DNS-профили", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenProfiles) { Text("Профили →") }
            }
            if (dnsProfiles.isEmpty()) {
                Text(
                    "Нет DNS-профилей. Импортируйте ключ stormdns://, cottendns://, slipnet://, dnst://, masterdns:// или soar:// во вкладке «Профили» — протокол и название определятся автоматически.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                dnsProfiles.forEach { profile ->
                    val on = selectedProfile?.id == profile.id
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            ProtocolChip(
                                profile.name.ifBlank { profile.server.host },
                                on,
                                modifier = Modifier.fillMaxWidth(),
                            ) { selectedProfileId = profile.id }
                            Text(
                                "${profile.protocol} · ${profile.server.host}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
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
                Text("DNS-резолверы", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { newResolver = true }) { Icon(Icons.Filled.Add, contentDescription = "Добавить резолверы") }
            }
            catalog.resolvers.forEach { item ->
                val on = selectedResolver?.id == item.id
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        ProtocolChip(item.name, on, modifier = Modifier.fillMaxWidth()) {
                            selectedResolverId = item.id
                            DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), item.id)
                        }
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
                        val next = catalog.copy(resolvers = catalog.resolvers.filterNot { it.id == item.id })
                        if (selectedResolverId == item.id) selectedResolverId = next.resolvers.firstOrNull()?.id.orEmpty()
                        persist(next)
                    }) { Icon(Icons.Filled.Delete, contentDescription = "Удалить") }
                }
            }
        }
    }

    val resolverDialog = editResolver
    if (newResolver || resolverDialog != null) {
        DnsResolverDialog(
            initial = resolverDialog,
            onDismiss = { newResolver = false; editResolver = null },
            onSave = { item ->
                val next = if (resolverDialog == null) catalog.resolvers + item else catalog.resolvers.map { if (it.id == item.id) item else it }
                persist(catalog.copy(resolvers = next))
                selectedResolverId = item.id
                newResolver = false
                editResolver = null
            },
        )
    }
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
