package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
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

@Composable
internal fun ServerOverviewScreen(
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
                Icon(Icons.Filled.Refresh, contentDescription = UiText.get(R.string.ui_obnovit))
            }
        }

        if (runningHere) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(UiText.get(R.string.ui_vypolnyaetsya_c35107, deployState.step), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text("${deployState.percent}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { vm.cancelDeploy() }) { Text(UiText.get(R.string.ui_ostanovit), color = MaterialTheme.colorScheme.error) }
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
            Text(if (installed) UiText.get(R.string.ui_status_ustanovlen) else UiText.get(R.string.ui_status_ne_ustanovlen), style = MaterialTheme.typography.bodySmall, color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (host.version.isNotBlank()) Text(UiText.get(R.string.ui_versiya_43e077, host.version), style = MaterialTheme.typography.bodySmall)
            if (host.hostPin.isNotBlank()) Text("SSH pin: ${host.hostPin.take(28)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!adminError.isNullOrBlank()) Text(adminError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (adminBusy) Text(UiText.get(R.string.ui_zagruzka_dannyh_servera), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val link = host.profileLink.ifBlank { deployState.config.takeIf { deployState.serverId == host.id } ?: "" }
        if (link.isNotBlank()) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(UiText.get(R.string.ui_ssylka_profilya), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Surface(shape = AppShapes.lg, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                    Text(link, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(text = UiText.get(R.string.ui_kopirovat), onClick = { copyText(ctx, link, UiText.get(R.string.ui_ssylka_skopirovana)) }, icon = Icons.Filled.ContentCopy, modifier = Modifier.weight(1f))
                    AppSecondaryButton(text = UiText.get(R.string.ui_qr_kod), onClick = { qrPayload = link }, icon = Icons.Filled.QrCode2, modifier = Modifier.weight(1f))
                }
                AppPrimaryButton(text = UiText.get(R.string.ui_dobavit_profil_v_prilozhenie), onClick = { if (vm.addFromLink(link)) vm.notify(UiText.get(R.string.ui_profil_dobavlen)) }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (panel != null) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(panel.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(panel.url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (panel.login.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(UiText.get(R.string.ui_login_04b3f2, panel.login), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { copyText(ctx, panel.login, UiText.get(R.string.ui_login_skopirovan)) }) { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) }
                }
                if (panel.password.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(UiText.get(R.string.ui_parol_31b618, panel.password.take(24), if (panel.password.length > 24) "…" else ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { copyText(ctx, panel.password, if (panel.notes.contains("Bearer")) UiText.get(R.string.ui_token_skopirovan) else UiText.get(R.string.ui_parol_skopirovan)) }) { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) }
                }
                if (panel.notes.isNotBlank()) Text(panel.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(text = UiText.get(R.string.ui_kopirovat_url), onClick = { copyText(ctx, panel.url, UiText.get(R.string.ui_url_skopirovan)) }, modifier = Modifier.weight(1f))
                    if (DeployAdmin.available(host) || host.kind == DeployKinds.CSQTT) {
                        AppPrimaryButton(text = UiText.get(R.string.ui_klienty_0b6318), onClick = onOpenClients, icon = Icons.Filled.People, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (panel == null && (DeployAdmin.available(host) || host.kind == DeployKinds.CSQTT)) {
            AppSectionCard {
                AppPrimaryButton(text = UiText.get(R.string.ui_klienty_i_klyuchi, clients.size), onClick = onOpenClients, icon = Icons.Filled.People, modifier = Modifier.fillMaxWidth())
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppSecondaryButton(
                text = if (showLogs) UiText.get(R.string.ui_svernut_zhurnal) else UiText.get(R.string.ui_zhurnal_poslednego_deploya),
                onClick = { showLogs = !showLogs },
                icon = Icons.Filled.Refresh,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showLogs) {
                Text(
                    deployState.logs.takeLast(4000).ifBlank { UiText.get(R.string.ui_zhurnal_poka_pust) },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            AppPrimaryButton(text = UiText.get(R.string.ui_ustanovit_obnovit_po_ssh), onClick = onDeploy, icon = Icons.Filled.CloudUpload, modifier = Modifier.fillMaxWidth())
            if (installed) {
                AppSecondaryButton(text = UiText.get(R.string.ui_udalit_s_vps), onClick = { confirmUninstall = true }, toneError = true, modifier = Modifier.fillMaxWidth())
            }
            AppSecondaryButton(text = UiText.get(R.string.ui_udalit_server_iz_spiska), onClick = { confirmDelete = true }, icon = Icons.Filled.Delete, toneError = true, modifier = Modifier.fillMaxWidth())
        }
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text(UiText.get(R.string.ui_udalit_server_na_vps)) },
            text = { Text(UiText.get(R.string.ui_server_budet_ostanovlen_i_udalen_po_ssh, kindInfo.title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    vm.deployServer(host, uninstall = true)
                }) { Text(UiText.get(R.string.ui_udalit), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmUninstall = false }) { Text(UiText.get(R.string.ui_otmena)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(UiText.get(R.string.ui_udalit_server)) },
            text = { Text(UiText.get(R.string.ui_zapis_budet_udalena_iz_prilozheniya_server_na_vp, host.name.ifBlank { host.host })) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteHost(host.id)
                    onBack()
                }) { Text(UiText.get(R.string.ui_udalit), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(UiText.get(R.string.ui_otmena)) } },
        )
    }
    qrPayload?.let { payload ->
        QrCodeDialog(
            title = host.name.ifBlank { UiText.get(R.string.ui_profil_a46c37) },
            payload = payload,
            onCopy = { copyText(ctx, payload, UiText.get(R.string.ui_ssylka_skopirovana)) },
            onDismiss = { qrPayload = null },
        )
    }
}
