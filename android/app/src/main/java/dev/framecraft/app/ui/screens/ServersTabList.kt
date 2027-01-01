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
internal fun ServerListScreen(
    hosts: List<ManagedHost>,
    onOpen: (ManagedHost) -> Unit,
    onAdd: () -> Unit,
) {
    val groups = hosts.groupBy { it.groupId.ifBlank { "legacy:${it.id}" } }.values.toList()
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = UiText.get(R.string.ui_servery),
            subtitle = UiText.get(R.string.ui_odin_vps_neskolko_protokolov_i_klyuchi),
        ) {
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_server), tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (hosts.isEmpty()) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(UiText.get(R.string.ui_servery_v_odnom_meste), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    UiText.get(R.string.ui_neskolko_protokolov_na_odnom_vps_ustanovka_po_ss),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_razvernut_vps),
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
                items(groups, key = { it.first().groupId.ifBlank { it.first().id } }) { group ->
                    val lead = group.first()
                    val multi = lead.groupId.isNotBlank()
                    val info = DeployKinds.info(lead.kind)
                    val title = if (multi) lead.groupName.ifBlank { lead.host } else lead.name.ifBlank { lead.host }
                    val installedCount = group.count { DeployKinds.isInstalled(it) }
                    val badge = if (multi) "$installedCount/${group.size}" else info.badge
                    val subtitle = if (multi) group.joinToString(" · ") { DeployKinds.info(it.kind).title }
                    else "${info.title} · ${lead.sshUser}@${lead.host}:${lead.sshPort}"
                    AppSectionCard(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { onOpen(lead) },
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = AppShapes.md,
                                color = if (multi && installedCount == 0) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (multi && installedCount == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!multi && lead.version.isNotBlank()) {
                                Surface(shape = AppShapes.md, color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Text(
                                        text = "v${lead.version}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        val status = if (multi) {
                            UiText.get(R.string.ui_ustanovleno_iz, lead.sshUser, lead.host, lead.sshPort, installedCount, group.size)
                        } else {
                            val installed = if (DeployKinds.isInstalled(lead)) UiText.get(R.string.ui_ustanovlen_242a09) else UiText.get(R.string.ui_ne_ustanovlen)
                            val ports = if (lead.kind == DeployKinds.OLCRTC) "" else UiText.get(R.string.ui_port_admin, DeployKinds.port(lead, "peerPort"), DeployKinds.port(lead, "adminPort"))
                            installed + ports
                        }
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (multi && installedCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
