package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        AppBackHeader(title = UiText.get(R.string.ui_klienty, DeployKinds.title(host.kind)), onBack = onBack) {
            if (available) IconButton(onClick = { vm.refreshServerClients(host) }) {
                Icon(Icons.Filled.Refresh, contentDescription = UiText.get(R.string.ui_obnovit))
            }
            if (canAdd) IconButton(onClick = { addOpen = true }) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit), tint = MaterialTheme.colorScheme.primary)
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
                Text(UiText.get(R.string.ui_oshibka_523167, error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (panel != null) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(panel.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(panel.url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (panel.login.isNotBlank()) Text(UiText.get(R.string.ui_login_04b3f2, panel.login), style = MaterialTheme.typography.bodySmall)
                if (panel.password.isNotBlank()) Text(UiText.get(R.string.ui_parol_token, panel.password.take(28), if (panel.password.length > 28) "…" else ""), style = MaterialTheme.typography.bodySmall)
                if (panel.notes.isNotBlank()) Text(panel.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(UiText.get(R.string.ui_kopirovat_url), { copyText(ctx, panel.url, UiText.get(R.string.ui_url_skopirovan)) }, Modifier.weight(1f))
                    if (panel.password.isNotBlank()) AppSecondaryButton(UiText.get(R.string.ui_kopirovat_parol), { copyText(ctx, panel.password, UiText.get(R.string.ui_skopirovano)) }, Modifier.weight(1f))
                }
            }
        }
        if (host.kind == DeployKinds.CSQTT) {
            AppSectionCard {
                Text(UiText.get(R.string.ui_csqtt_upravlyaetsya_cherez_veb_panel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (!available) {
            AppSectionCard {
                Text(UiText.get(R.string.ui_snachala_ustanovite_server_chtoby_upravlyat_klie), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (clients.isEmpty() && !busy) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(UiText.get(R.string.ui_klientov_poka_net), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (canAdd) AppPrimaryButton(UiText.get(R.string.ui_dobavit_klienta), { addOpen = true }, icon = Icons.Filled.Add, modifier = Modifier.fillMaxWidth())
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
                            if (c.disabled) Text(UiText.get(R.string.ui_vykl), style = MaterialTheme.typography.labelSmall, color = colors.error)
                        }
                        val meta = buildList {
                            if (c.expiresAt > 0) add(expiryLabel(c.expiresAt))
                            if (c.upBytes > 0 || c.downBytes > 0) add("↑${formatBytes(c.upBytes)} ↓${formatBytes(c.downBytes)}")
                            if (c.devices > 0) add(UiText.get(R.string.ui_ustroystv, c.devices))
                            if (c.maxDevices > 0) add(UiText.get(R.string.ui_limit_346946, c.maxDevices))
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
            onCopy = { text -> copyText(ctx, text, UiText.get(R.string.ui_skopirovano)) },
        )
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(UiText.get(R.string.ui_udalit_klienta)) },
            text = { Text(UiText.get(R.string.ui_perestanet_podklyuchatsya_k_serveru, c.title)) },
            confirmButton = { TextButton(onClick = { removing = null; vm.deleteServerClient(host, c) }) { Text(UiText.get(R.string.ui_udalit), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(UiText.get(R.string.ui_otmena)) } },
        )
    }
    confirmUnbind?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmUnbind = null },
            title = { Text(UiText.get(R.string.ui_otvyazat_ustroystva)) },
            text = { Text(UiText.get(R.string.ui_ustroystvo_klienta_budet_otvyazano_ot_servera, c.title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = null
                    val device = c.detail.split(",").firstOrNull()?.trim().orEmpty()
                    vm.unbindServerClient(host, c, device)
                }) { Text(UiText.get(R.string.ui_otvyazat), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmUnbind = null }) { Text(UiText.get(R.string.ui_otmena)) } },
        )
    }
    qrPayload?.let { payload ->
        QrCodeDialog(
            title = UiText.get(R.string.ui_ssylka_klienta),
            payload = payload,
            onCopy = { copyText(ctx, payload, UiText.get(R.string.ui_ssylka_skopirovana)) },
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
        title = { Text(if (initial == null) UiText.get(R.string.ui_novyy_klient) else UiText.get(R.string.ui_izmenit_klienta)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text(if (kind == DeployKinds.FREETURN) UiText.get(R.string.ui_imya_klienta) else UiText.get(R.string.ui_imya_metka)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (isOpenFlux) {
                    OutlinedTextField(docUrl, { docUrl = it.trim() }, label = { Text(UiText.get(R.string.ui_ssylka_na_dokument_doc_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = initial == null)
                }
                if (kind == DeployKinds.QWDTT || kind == DeployKinds.WDTT_PLUS) {
                    OutlinedTextField(hashes, { hashes = it }, label = { Text(UiText.get(R.string.ui_vk_hashes_cherez_zapyatuyu)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (!isOpenFlux && kind != DeployKinds.FREETURN) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text(if (initial == null) UiText.get(R.string.ui_dney) else UiText.get(R.string.ui_prodlit_dney)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        if (kind != DeployKinds.WDTT_PLUS) {
                            OutlinedTextField(maxDevices, { maxDevices = it.filter(Char::isDigit) }, label = { Text(UiText.get(R.string.ui_ustroystv_b5f91d)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (kind == DeployKinds.WDTT_PLUS) {
                    OutlinedTextField(password, { password = it }, label = { Text(if (initial == null) UiText.get(R.string.ui_parol_neobyazatelno) else UiText.get(R.string.ui_novyy_parol_neobyazatelno)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSubmit(
                    label.trim().ifBlank { if (kind == DeployKinds.FREETURN) "client" else UiText.get(R.string.ui_klient) },
                    hashes.trim(),
                    days.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    maxDevices.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    password.trim(),
                    docUrl.trim(),
                )
            }) { Text(if (initial == null) UiText.get(R.string.ui_sozdat) else UiText.get(R.string.ui_sohranit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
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
                    IconButton(onClick = { onCopy(client.password) }) { Icon(Icons.Filled.ContentCopy, contentDescription = UiText.get(R.string.ui_kopirovat), modifier = Modifier.size(18.dp)) }
                }
                if (client.hashes.isNotBlank()) {
                    Text("Hashes: ${client.hashes}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (client.detail.isNotBlank()) {
                    Text(client.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (client.expiresAt > 0) Text(expiryLabel(client.expiresAt), style = MaterialTheme.typography.bodySmall)
                Text(UiText.get(R.string.ui_trafik_ae9b56, formatBytes(client.upBytes), formatBytes(client.downBytes)), style = MaterialTheme.typography.bodySmall)
                if (client.disabled) Text(UiText.get(R.string.ui_otklyuchen_3bf714), style = MaterialTheme.typography.bodySmall, color = colors.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(UiText.get(R.string.ui_ssylka_i_qr), onLink, icon = Icons.Filled.QrCode2, modifier = Modifier.weight(1f))
                    AppSecondaryButton(UiText.get(R.string.ui_izmenit), onEdit, icon = Icons.Filled.Edit, modifier = Modifier.weight(1f))
                }
                if (host.kind in setOf(DeployKinds.QWDTT, DeployKinds.WDTT_PLUS, DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY)) {
                    AppSecondaryButton(if (client.disabled) UiText.get(R.string.ui_vklyuchit) else UiText.get(R.string.ui_otklyuchit), onToggle, modifier = Modifier.fillMaxWidth())
                }
                if (host.kind in setOf(DeployKinds.QWDTT, DeployKinds.MRTT, DeployKinds.WDTT_PLUS) && client.detail.isNotBlank()) {
                    AppSecondaryButton(UiText.get(R.string.ui_otvyazat_ustroystva_9fa174), onUnbind, modifier = Modifier.fillMaxWidth())
                }
                AppSecondaryButton(UiText.get(R.string.ui_udalit_klienta_a7ffda), onDelete, icon = Icons.Filled.Delete, toneError = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
