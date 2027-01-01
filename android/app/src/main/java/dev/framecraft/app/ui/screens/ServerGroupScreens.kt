package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        AppBackHeader(title = lead.groupName.ifBlank { lead.host.ifBlank { UiText.get(R.string.ui_server) } }, onBack = onBack) {
            IconButton(onClick = { pick = true }) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_protokol), tint = MaterialTheme.colorScheme.primary)
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("VPS ${lead.host}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${lead.sshUser}@${lead.host}:${lead.sshPort}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(UiText.get(R.string.ui_ustan, installedCount, members.size), installedCount > 0)
            }
            if (lead.hostPin.isNotBlank()) {
                Text("SSH pin: ${lead.hostPin.take(28)}…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (runningHere) {
                Text(UiText.get(R.string.ui_vypolnyaetsya_868f68, deployState.step, deployState.percent), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                LinearProgressIndicator(progress = { deployState.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Text(
                UiText.get(R.string.ui_protokoly_rabotayut_otdelnymi_sluzhbami_na_vps_v),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (manageable != null) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_klyuchi_i_ssylki_protokolov),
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
                    StatusPill(if (installed) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl), installed)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (installed) UiText.get(R.string.ui_ustanovlen, if (h.version.isNotBlank()) " · v${h.version}" else "") else UiText.get(R.string.ui_ne_ustanovlen_b61d74),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ports.isNotBlank()) {
                    Text(UiText.get(R.string.ui_porty, ports), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            IconButton(onClick = { copyText(ctx, link, UiText.get(R.string.ui_ssylka_skopirovana)) }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = UiText.get(R.string.ui_kopirovat_ssylku), modifier = Modifier.padding(2.dp))
                            }
                        }
                    }
                    if (!link.startsWith("http")) {
                        AppSecondaryButton(
                            text = UiText.get(R.string.ui_dobavit_profil_v_prilozhenie),
                            onClick = { if (vm.addFromLink(link)) vm.notify(UiText.get(R.string.ui_profil_dobavlen)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                AppPrimaryButton(
                    text = if (installed) UiText.get(R.string.ui_nastroit_obnovit_po_ssh) else UiText.get(R.string.ui_ustanovit_po_ssh),
                    onClick = { onDeploy(h.id) },
                    icon = Icons.Filled.CloudUpload,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (keysReady) {
                        AppSecondaryButton(
                            text = if (h.kind == DeployKinds.CSQTT) UiText.get(R.string.ui_panel_i_klyuchi) else UiText.get(R.string.ui_klyuchi_i_klienty),
                            onClick = { onClients(h.id) },
                            icon = Icons.Filled.People,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_otkryt_udalit),
                        onClick = { onOpenHost(h.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(UiText.get(R.string.ui_novyy_protokol), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                UiText.get(R.string.ui_dobavte_sovmestimyy_protokol_na_etot_vps_svobodn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_dobavit_protokol),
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
